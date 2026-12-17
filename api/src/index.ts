import type { ExportedHandler } from "cloudflare:workers";
import { createRemoteJWKSet, jwtVerify } from "jose";

export interface Env {
  /** D1 database binding (user profiles + notices). */
  DB: D1Database;
  /** Non-secret Supabase project config. */
  SUPABASE_URL?: string;
  SUPABASE_JWT_ISSUER?: string;
  // SUPABASE_JWT_SECRET removed: Supabase access tokens are now ES256 and are
  // verified against Supabase's public JWKS endpoint, not a shared HMAC secret.
}

type Json = Record<string, unknown>;

/* ------------------------------------------------------------------ */
/* helpers                                                            */
/* ------------------------------------------------------------------ */

function json(body: unknown, status = 200): Response {
  return Response.json(body, {
    status,
    headers: { "Content-Type": "application/json" },
  });
}

function error(message: string, status = 400): Response {
  return json({ error: message }, status);
}

function requireField(record: Json, field: string): string {
  const value = record[field];
  if (value === undefined || value === null || value === "") {
    throw new Error(`missing required field: ${field}`);
  }
  return String(value);
}

/* ------------------------------------------------------------------ */
/* auth                                                               */
/* ------------------------------------------------------------------ */

/** Cached remote JWK set for verifying Supabase ES256 access tokens. */
let jwkSet: ReturnType<typeof createRemoteJWKSet> | null = null;

function getJwkSet(env: Env): ReturnType<typeof createRemoteJWKSet> {
  if (jwkSet) return jwkSet;
  const supabaseUrl = env.SUPABASE_URL;
  if (!supabaseUrl) {
    throw new Error("server not configured: SUPABASE_URL");
  }
  jwkSet = createRemoteJWKSet(
    new URL("/auth/v1/.well-known/jwks.json", supabaseUrl),
  );
  return jwkSet;
}

/** Extracts and verifies the Bearer access token. Returns the subject (user id). */
async function authenticatedUserId(
  request: Request,
  env: Env,
): Promise<string> {
  const auth = request.headers.get("Authorization");
  if (!auth || !auth.startsWith("Bearer ")) {
    throw new Error("missing Authorization: Bearer <access_token>");
  }
  const token = auth.slice("Bearer ".length).trim();
  if (!token) throw new Error("missing access token");

  const issuer = env.SUPABASE_JWT_ISSUER;
  if (!issuer) {
    throw new Error("server not configured: SUPABASE_JWT_ISSUER");
  }

  const jwks = getJwkSet(env);
  const { payload } = await jwtVerify(token, jwks, {
    algorithms: ["ES256"],
    issuer,
    audience: "authenticated",
  });

  const sub = payload.sub;
  if (!sub || typeof sub !== "string") {
    throw new Error("JWT has no subject");
  }
  return String(sub);
}

/** The caller's trusted class/section memberships (server-managed roles). */
type Membership = { classId: string; sectionId: string | null; role: string };

async function getMemberships(
  env: Env,
  userId: string,
): Promise<Membership[]> {
  const { results } = await env.DB.prepare(
    `SELECT class_id, section_id, role
     FROM class_memberships
     WHERE user_id = ?`,
  )
    .bind(userId)
    .all();
  const rows = (results ?? []) as Json[];
  return rows.map((row) => ({
    classId: String(row.class_id),
    sectionId: row.section_id == null ? null : String(row.section_id),
    role: String(row.role),
  }));
}

/** True if the caller may read notices in (classId, sectionId). */
function canAccess(
  memberships: Membership[],
  classId: string,
  sectionId: string | null,
): boolean {
  return memberships.some((m) => {
    if (m.classId !== classId) return false;
    // Class-wide notices are readable by any member of the class.
    if (sectionId === null) return true;
    // Section-scoped notices require membership in that section.
    return m.sectionId === sectionId || m.sectionId === null;
  });
}

/** True if the caller is a rep who may publish/edit in (classId, sectionId). */
function isRepFor(
  memberships: Membership[],
  classId: string,
  sectionId: string | null,
): boolean {
  return memberships.some(
    (m) =>
      m.role === "rep" &&
      m.classId === classId &&
      (m.sectionId === null ||
        m.sectionId === sectionId ||
        sectionId === null),
  );
}

/* ------------------------------------------------------------------ */
/* notice serialization                                               */
/* ------------------------------------------------------------------ */

function noticeRowToJson(row: Json): Json {
  const createdAt = String(row.created_at ?? "");
  const updatedAt = String(row.updated_at ?? "");
  return {
    id: row.id,
    title: row.title,
    body: row.body,
    deadline: row.deadline ?? null,
    publisher_id: row.publisher_id,
    audience: row.audience,
    class_id: row.class_id,
    section_id: row.section_id ?? null,
    created_at: createdAt,
    updated_at: updatedAt,
    // Label corrected notices as updated (deadline or content changed).
    updated: updatedAt !== createdAt,
  };
}

/* ------------------------------------------------------------------ */
/* routes                                                             */
/* ------------------------------------------------------------------ */

export default {
  async fetch(
    request: Request,
    env: Env,
    ctx: ExecutionContext,
  ): Promise<Response> {
    const url = new URL(request.url);
    const path = url.pathname;
    const method = request.method;

    /* Phase 0 health endpoint (preserved). */
    if (path === "/health" && method === "GET") {
      return json({ status: "ok", service: "noticesync" });
    }

    /* -------------------------------------------------------------- */
    /*  GET /me  —  return the caller's profile (or 404 if none yet)  */
    /* -------------------------------------------------------------- */
    if (path === "/me" && method === "GET") {
      let userId: string;
      try {
        userId = await authenticatedUserId(request, env);
      } catch (e) {
        return error(String(e?.message ?? e), 401);
      }

      const result = await env.DB.prepare(
        "SELECT * FROM profiles WHERE id = ?",
      )
        .bind(userId)
        .first();

      if (!result) {
        return json(
          { profile: null, onboardingRequired: true },
          200,
        );
      }

      // Expose the caller's notice-publishing permissions, derived from the
      // trusted class_memberships table (never from the editable profile).
      const memberships = await getMemberships(env, userId);
      const publishTargets = memberships
        .filter((m) => m.role === "rep")
        .map((m) => ({ class_id: m.classId, section_id: m.sectionId }));
      const canPublish = publishTargets.length > 0;

      return json(
        {
          profile: {
            ...profileRowToJson(result),
            can_publish: canPublish,
            publish_targets: publishTargets,
          },
          onboardingRequired: false,
        },
        200,
      );
    }

    /* -------------------------------------------------------------- */
    /*  PUT /me  —  create / update the caller's profile              */
    /* -------------------------------------------------------------- */
    if (path === "/me" && method === "PUT") {
      let userId: string;
      try {
        userId = await authenticatedUserId(request, env);
      } catch (e) {
        return error(String(e?.message ?? e), 401);
      }

      let body: Json;
      try {
        body = (await request.json()) as Json;
      } catch {
        return error("invalid JSON body", 400);
      }

      // Roles are server-assigned; never allow the client to set/change them.
      if ("role" in body && body.role !== undefined) {
        return error("role is server-assigned and cannot be changed", 400);
      }

      let fullName: string, username: string, college: string;
      let courseBranch: string, batchYear: number, semester: number;
      let section: string;
      let labGroup: string | null = null;
      let rollNumber: string | null = null;
      let erpNumber: string | null = null;

      try {
        fullName = requireField(body, "full_name");
        username = requireField(body, "username");
        college = requireField(body, "college");
        courseBranch = requireField(body, "course_branch");
        batchYear = Number(requireField(body, "batch_year"));
        semester = Number(requireField(body, "semester"));
        section = requireField(body, "section");
        if (!Number.isInteger(batchYear) || batchYear < 1900 || batchYear > 2100) {
          throw new Error("invalid batch_year");
        }
        if (!Number.isInteger(semester) || semester < 1 || semester > 12) {
          throw new Error("invalid semester");
        }
        if ("lab_group" in body && body.lab_group !== null && body.lab_group !== undefined) {
          labGroup = String(body.lab_group) || null;
        }
        if ("roll_number" in body && body.roll_number !== null && body.roll_number !== undefined) {
          rollNumber = String(body.roll_number) || null;
        }
        if ("erp_number" in body && body.erp_number !== null && body.erp_number !== undefined) {
          erpNumber = String(body.erp_number) || null;
        }
      } catch (e) {
        return error(String(e?.message ?? e), 400);
      }

      // Enforce case-insensitive username uniqueness.
      const existing = await env.DB.prepare(
        "SELECT id FROM profiles WHERE lower(username) = lower(?) AND id != ?",
      )
        .bind(username, userId)
        .first();
      if (existing) {
        return error("username is already taken", 409);
      }

      // Upsert the profile. New users are assigned the student role.
      const now = new Date().toISOString();
      await env.DB.prepare(
        `INSERT INTO profiles (
          id, full_name, username, college, course_branch, batch_year,
          semester, section, lab_group, roll_number, erp_number,
          role, created_at, updated_at
        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'student', ?, ?)
        ON CONFLICT(id) DO UPDATE SET
          full_name = excluded.full_name,
          username = excluded.username,
          college = excluded.college,
          course_branch = excluded.course_branch,
          batch_year = excluded.batch_year,
          semester = excluded.semester,
          section = excluded.section,
          lab_group = excluded.lab_group,
          roll_number = excluded.roll_number,
          erp_number = excluded.erp_number,
          updated_at = excluded.updated_at`,
      )
        .bind(
          userId,
          fullName,
          username,
          college,
          courseBranch,
          batchYear,
          semester,
          section,
          labGroup,
          rollNumber,
          erpNumber,
          now,
          now,
        )
        .run();

      const row = await env.DB.prepare("SELECT * FROM profiles WHERE id = ?")
        .bind(userId)
        .first();
      return json({ profile: profileRowToJson(row as Json) });
    }

    /* -------------------------------------------------------------- */
    /*  GET /notices  —  list notices the caller is eligible to read  */
    /* -------------------------------------------------------------- */
    if (path === "/notices" && method === "GET") {
      let userId: string;
      try {
        userId = await authenticatedUserId(request, env);
      } catch (e) {
        return error(String(e?.message ?? e), 401);
      }

      const memberships = await getMemberships(env, userId);
      const { results } = await env.DB.prepare(
        `SELECT DISTINCT n.*
         FROM notices n
         WHERE n.class_id IN (
           SELECT class_id FROM class_memberships WHERE user_id = ?
         )
         AND (
           n.audience = 'class'
           OR n.section_id IN (
             SELECT section_id FROM class_memberships
             WHERE user_id = ? AND section_id IS NOT NULL
           )
         )
         ORDER BY n.created_at DESC`,
      )
        .bind(userId, userId)
        .all();
      const rows = (results ?? []) as Json[];
      return json(
        {
          notices: rows
            .map(noticeRowToJson)
            .filter((n) =>
              canAccess(
                memberships,
                String(n.class_id),
                n.section_id == null ? null : String(n.section_id),
              ),
            ),
        },
        200,
      );
    }

    /* -------------------------------------------------------------- */
    /*  GET /notices/:id  —  read a single notice (audience-filtered) */
    /* -------------------------------------------------------------- */
    const noticeMatch = path.match(/^\/notices\/([^\/]+)$/);
    if (noticeMatch && method === "GET") {
      let userId: string;
      try {
        userId = await authenticatedUserId(request, env);
      } catch (e) {
        return error(String(e?.message ?? e), 401);
      }
    const noticeId = noticeMatch[1];

      const memberships = await getMemberships(env, userId);
      const result = await env.DB.prepare(
        `SELECT n.*
         FROM notices n
         WHERE n.id = ?
           AND n.class_id IN (
             SELECT class_id FROM class_memberships WHERE user_id = ?
           )
           AND (
             n.audience = 'class'
             OR n.section_id IN (
               SELECT section_id FROM class_memberships
               WHERE user_id = ? AND section_id IS NOT NULL
             )
           )`,
      )
        .bind(noticeId, userId, userId)
        .first();
      if (!result) {
        return json({ error: "not found" }, 404);
      }
      const row = result as Json;
      if (
        !canAccess(
          memberships,
          String(row.class_id),
          row.section_id == null ? null : String(row.section_id),
        )
      ) {
        return json({ error: "not found" }, 404);
      }
      return json({ notice: noticeRowToJson(row) }, 200);
    }

    /* -------------------------------------------------------------- */
    /*  POST /notices  —  publish a notice (class rep only)           */
    /* -------------------------------------------------------------- */
    if (path === "/notices" && method === "POST") {
      let userId: string;
      try {
        userId = await authenticatedUserId(request, env);
      } catch (e) {
        return error(String(e?.message ?? e), 401);
      }

      let body: Json;
      try {
        body = (await request.json()) as Json;
      } catch {
        return error("invalid JSON body", 400);
      }

      let title: string, bodyText: string;
      let audience: string, classId: string, sectionId: string | null;
      let deadline: string | null = null;

      try {
        title = requireField(body, "title");
        bodyText = requireField(body, "body");
        classId = requireField(body, "class_id");
        audience = body.audience == null ? "class" : String(body.audience);
        if (audience !== "class" && audience !== "section") {
          throw new Error("invalid audience");
        }
        sectionId =
          audience === "section" ? requireField(body, "section_id") : null;
        if ("deadline" in body && body.deadline !== null && body.deadline !== undefined) {
          deadline = String(body.deadline) || null;
        }
      } catch (e) {
        return error(String(e?.message ?? e), 400);
      }

      const memberships = await getMemberships(env, userId);
      if (!isRepFor(memberships, classId, sectionId)) {
        return error("not authorized to publish notices for this class", 403);
      }

      const id = crypto.randomUUID();
      const now = new Date().toISOString();
      await env.DB.prepare(
        `INSERT INTO notices (
          id, title, body, deadline, publisher_id, audience,
          class_id, section_id, created_at, updated_at
        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`,
      )
        .bind(
          id,
          title,
          bodyText,
          deadline,
          userId,
          audience,
          classId,
          sectionId,
          now,
          now,
        )
        .run();

      const row = await env.DB.prepare("SELECT * FROM notices WHERE id = ?")
        .bind(id)
        .first();
      return json({ notice: noticeRowToJson(row as Json) }, 200);
    }

    /* -------------------------------------------------------------- */
    /*  PUT /notices/:id  —  edit a notice (class rep only)           */
    /* -------------------------------------------------------------- */
    if (noticeMatch && method === "PUT") {
      let userId: string;
      try {
        userId = await authenticatedUserId(request, env);
      } catch (e) {
        return error(String(e?.message ?? e), 401);
      }
      const noticeId = noticeMatch[1];

      let body: Json;
      try {
        body = (await request.json()) as Json;
      } catch {
        return error("invalid JSON body", 400);
      }

      const existing = await env.DB.prepare(
        "SELECT * FROM notices WHERE id = ?",
      )
        .bind(noticeId)
        .first();
      if (!existing) {
        return json({ error: "not found" }, 404);
      }
      const row = existing as Json;

      let title: string, bodyText: string;
      let audience: string, classId: string, sectionId: string | null;
      let deadline: string | null = null;

      try {
        title = requireField(body, "title");
        bodyText = requireField(body, "body");
        classId = requireField(body, "class_id");
        audience = body.audience == null ? "class" : String(body.audience);
        if (audience !== "class" && audience !== "section") {
          throw new Error("invalid audience");
        }
        sectionId =
          audience === "section" ? requireField(body, "section_id") : null;
        if ("deadline" in body && body.deadline !== null && body.deadline !== undefined) {
          deadline = String(body.deadline) || null;
        }
      } catch (e) {
        return error(String(e?.message ?? e), 400);
      }

      const memberships = await getMemberships(env, userId);
      if (
        !isRepFor(memberships, String(row.class_id), row.section_id == null ? null : String(row.section_id))
      ) {
        return error("not authorized to edit this notice", 403);
      }
      // Reject retargeting a notice to a class/section the caller is not a rep for.
      if (!isRepFor(memberships, classId, sectionId)) {
        return error("not authorized to publish notices for this class", 403);
      }

      const now = new Date().toISOString();
      await env.DB.prepare(
        `UPDATE notices SET
          title = ?, body = ?, deadline = ?, audience = ?,
          class_id = ?, section_id = ?, updated_at = ?
        WHERE id = ?`,
      )
        .bind(
          title,
          bodyText,
          deadline,
          audience,
          classId,
          sectionId,
          now,
          noticeId,
        )
        .run();

      const updated = await env.DB.prepare("SELECT * FROM notices WHERE id = ?")
        .bind(noticeId)
        .first();
      return json({ notice: noticeRowToJson(updated as Json) }, 200);
    }

    return json({ error: "not found" }, 404);
  },
} satisfies ExportedHandler<Env>;

function profileRowToJson(row: Json): Json {
  return {
    id: row.id,
    full_name: row.full_name,
    username: row.username,
    college: row.college,
    course_branch: row.course_branch,
    batch_year: row.batch_year,
    semester: row.semester,
    section: row.section,
    lab_group: row.lab_group ?? null,
    roll_number: row.roll_number ?? null,
    erp_number: row.erp_number ?? null,
    role: row.role,
    created_at: row.created_at,
    updated_at: row.updated_at,
  };
}
