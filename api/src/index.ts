import type { ExportedHandler } from "cloudflare:workers";
import { createRemoteJWKSet, jwtVerify } from "jose";
import releaseMetadata from "./release-metadata.json";

export interface Env {
  /** D1 database binding (user profiles + notices). */
  DB: D1Database;
  /** Non-secret Supabase project config. */
  SUPABASE_URL?: string;
  SUPABASE_JWT_ISSUER?: string;
  // SUPABASE_JWT_SECRET removed: Supabase access tokens are now ES256 and are
  // verified against Supabase's public JWKS endpoint, not a shared HMAC secret.
  /** Firebase service-account JSON (secret; set via `wrangler secret put`). */
  FCM_SERVICE_ACCOUNT_JSON?: string | Json;
  /** Optional FCM endpoint override for local integration tests. */
  FCM_ENDPOINT?: string;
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

function isUniqueConstraintError(e: unknown): boolean {
  const message = String((e as { message?: string } | null)?.message ?? e);
  return /unique constraint failed/i.test(message);
}

/* ------------------------------------------------------------------ */
/* optional academic group (separate from section)                     */
/* ------------------------------------------------------------------ */

type GroupType = "NONE" | "ALPHABET" | "NUMBER";

const GROUP_VALUE_MAX_LENGTH = 10;

function parseGroupType(raw: unknown): GroupType | null {
  if (typeof raw !== "string") return null;
  const value = raw.trim().toUpperCase();
  return value === "NONE" || value === "ALPHABET" || value === "NUMBER"
    ? value
    : null;
}

function normalizeGroupValue(type: GroupType, raw: unknown): string | null {
  if (type === "NONE") return null;
  if (typeof raw !== "string" && typeof raw !== "number") return null;
  const trimmed = String(raw).trim();
  if (type === "ALPHABET") {
    if (!new RegExp(`^[A-Za-z]{1,${GROUP_VALUE_MAX_LENGTH}}$`).test(trimmed)) {
      return null;
    }
    return trimmed.toUpperCase();
  }
  if (!/^\d{1,4}$/.test(trimmed)) return null;
  const number = Number(trimmed);
  if (!Number.isInteger(number) || number < 1 || number > 9999) return null;
  return String(number);
}

function canonicalLabGroup(type: GroupType, value: string | null): string | null {
  if (type === "NONE" || !value) return null;
  return `Group ${value}`;
}

/**
 * Best-effort classification of legacy free-text `lab_group` values.
 * Combined labels like "B/2" are intentionally NOT guessed and return null so
 * they stay legacy text requiring explicit review/edit.
 */
function parseLegacyLabGroup(raw: unknown): { type: GroupType; value: string } | null {
  if (typeof raw !== "string") return null;
  const text = raw.trim();
  if (!text) return null;
  const prefixed = /^(?:group|grp\.?)\s*[-:#]?\s*(.+)$/i.exec(text);
  const withoutPrefix = (prefixed ? prefixed[1] : text).trim();
  const alphabet = /^(?:alphabet(?:ic)?)\s*[-:#]?\s*([A-Za-z]{1,10})$/i.exec(text);
  if (alphabet) {
    const value = normalizeGroupValue("ALPHABET", alphabet[1]);
    return value ? { type: "ALPHABET", value } : null;
  }
  const numeric = /^(?:number|numeric)\s*[-:#]?\s*(\d{1,4})$/i.exec(text);
  if (numeric) {
    const value = normalizeGroupValue("NUMBER", numeric[1]);
    return value ? { type: "NUMBER", value } : null;
  }
  if (/^[A-Za-z]{1,10}\s*\/\s*\d{1,4}$/.test(withoutPrefix)) return null;
  if (/^\d{1,4}$/.test(withoutPrefix)) {
    const value = normalizeGroupValue("NUMBER", withoutPrefix);
    return value ? { type: "NUMBER", value } : null;
  }
  if (/^[A-Za-z]{1,10}$/.test(withoutPrefix)) {
    const value = normalizeGroupValue("ALPHABET", withoutPrefix);
    return value ? { type: "ALPHABET", value } : null;
  }
  return null;
}

type ResolvedProfileGroup = {
  type: GroupType;
  value: string | null;
  labGroup: string | null;
};

/**
 * Resolves typed group columns with legacy fallback. Typed ALPHABET/NUMBER
 * values are authoritative; when the typed column is NONE/absent, simple
 * legacy `lab_group` text is derived into typed fields on read. Combined or
 * unknown legacy text stays as-is with NONE/null.
 */
function resolveProfileGroup(row: Json): ResolvedProfileGroup {
  const storedType = parseGroupType(row.group_type);
  if (storedType === "ALPHABET" || storedType === "NUMBER") {
    const value = normalizeGroupValue(storedType, row.group_value);
    if (value) {
      return {
        type: storedType,
        value,
        labGroup: canonicalLabGroup(storedType, value),
      };
    }
  }
  const legacy =
    typeof row.lab_group === "string" && row.lab_group.trim()
      ? row.lab_group.trim()
      : null;
  const parsed = parseLegacyLabGroup(legacy);
  if (parsed) {
    return { type: parsed.type, value: parsed.value, labGroup: legacy };
  }
  return { type: "NONE", value: null, labGroup: legacy };
}

type NormalizedProfileGroup = ResolvedProfileGroup;

/**
 * Validates group fields on PUT /me. New clients send `group_type` (and
 * `group_value`); older clients only send `lab_group`, which is classified
 * when unambiguous. Invalid typed input is rejected rather than coerced.
 */
function normalizeProfileGroupInput(body: Json): NormalizedProfileGroup {
  const hasTypedGroup =
    "group_type" in body && body.group_type !== undefined && body.group_type !== null;
  const rawLabGroup =
    "lab_group" in body && body.lab_group !== undefined && body.lab_group !== null
      ? String(body.lab_group).trim()
      : "";
  const labGroup = rawLabGroup || null;

  if (!hasTypedGroup) {
    const parsed = parseLegacyLabGroup(labGroup);
    if (parsed) {
      return {
        type: parsed.type,
        value: parsed.value,
        labGroup,
      };
    }
    return { type: "NONE", value: null, labGroup };
  }

  const type = parseGroupType(body.group_type);
  if (!type) throw new Error("invalid group_type");
  if (type === "NONE") {
    const rawValue = body.group_value;
    if (
      rawValue !== undefined &&
      rawValue !== null &&
      String(rawValue).trim() !== ""
    ) {
      throw new Error("group_value is not allowed when group_type is NONE");
    }
    // Preserve only unresolved legacy text (e.g. "B/2") when no typed group is
    // selected; simple legacy values would otherwise re-derive on read.
    const preservedLegacy =
      labGroup && parseLegacyLabGroup(labGroup) === null ? labGroup : null;
    return { type: "NONE", value: null, labGroup: preservedLegacy };
  }

  const value = normalizeGroupValue(type, body.group_value);
  if (!value) throw new Error("invalid group_value");
  return {
    type,
    value,
    labGroup: canonicalLabGroup(type, value),
  };
}

/* ------------------------------------------------------------------ */
/* permanent public NID                                               */
/* ------------------------------------------------------------------ */

const NID_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"; // 32 unambiguous chars

function generateNidCandidate(): string {
  const bytes = new Uint8Array(8);
  crypto.getRandomValues(bytes);
  let out = "";
  for (let i = 0; i < bytes.length; i++) {
    out += NID_ALPHABET[bytes[i] % NID_ALPHABET.length];
  }
  return `NS-${out}`;
}

/**
 * Allocates a fresh NID by reserving it in nid_registry first. The registry
 * primary key enforces uniqueness in D1; collisions are retried. Registry rows
 * are never removed after being issued to a profile, so NIDs stay reserved
 * even if the profile is later deleted.
 */
async function allocateNid(env: Env, userId: string): Promise<string> {
  const now = new Date().toISOString();
  let lastError: unknown = null;
  for (let attempt = 0; attempt < 16; attempt++) {
    const nid = generateNidCandidate();
    try {
      await env.DB.prepare(
        "INSERT INTO nid_registry (nid, user_id, issued_at) VALUES (?, ?, ?)",
      )
        .bind(nid, userId, now)
        .run();
      return nid;
    } catch (e) {
      lastError = e;
      if (!isUniqueConstraintError(e)) throw e;
    }
  }
  throw lastError ?? new Error("could not allocate a unique NID");
}

/** Releases a reservation that was never attached to a profile row. */
async function releaseUnusedNid(env: Env, nid: string, userId: string) {
  await env.DB.prepare(
    "DELETE FROM nid_registry WHERE nid = ? AND user_id = ?",
  )
    .bind(nid, userId)
    .run();
}

/** Returns the profile row with a permanent NID, assigning one if missing. */
async function ensureProfileNid(env: Env, userId: string, row: Json): Promise<Json> {
  const current = typeof row.nid === "string" ? row.nid.trim() : "";
  if (current) return row;
  const nid = await allocateNid(env, userId);
  const result = await env.DB.prepare(
    "UPDATE profiles SET nid = ? WHERE id = ? AND (nid IS NULL OR nid = '')",
  )
    .bind(nid, userId)
    .run();
  if ((result.meta?.changes ?? 0) > 0) {
    return { ...row, nid };
  }
  // A concurrent request assigned an NID first (or the profile disappeared).
  await releaseUnusedNid(env, nid, userId);
  const refreshed = await env.DB.prepare("SELECT * FROM profiles WHERE id = ?")
    .bind(userId)
    .first();
  return (refreshed as Json | null) ?? row;
}

/* ------------------------------------------------------------------ */
/* groups helpers                                                     */
/* ------------------------------------------------------------------ */

type GroupMembership = { role: string; audienceLabel: string | null };

async function getGroupMembership(
  env: Env,
  groupId: string,
  userId: string,
): Promise<GroupMembership | null> {
  const row = await env.DB.prepare(
    "SELECT role, audience_label FROM group_members WHERE group_id = ? AND user_id = ?",
  )
    .bind(groupId, userId)
    .first();
  if (!row) return null;
  const r = row as Json;
  return {
    role: String(r.role),
    audienceLabel: r.audience_label == null ? null : String(r.audience_label),
  };
}

function parseAliasesJson(value: unknown): string[] {
  if (typeof value !== "string" || !value.trim()) return [];
  try {
    const parsed = JSON.parse(value);
    if (!Array.isArray(parsed)) return [];
    return parsed.map((v) => String(v)).filter((v) => v.trim().length > 0);
  } catch {
    return [];
  }
}

async function getGroupLabels(
  env: Env,
  groupId: string,
): Promise<Array<{ label: string; aliases: string[] }>> {
  const { results } = await env.DB.prepare(
    "SELECT label, aliases_json FROM group_labels WHERE group_id = ? ORDER BY lower(label)",
  )
    .bind(groupId)
    .all();
  return ((results ?? []) as Json[]).map((row) => ({
    label: String(row.label),
    aliases: parseAliasesJson(row.aliases_json),
  }));
}

async function getGroupMembers(env: Env, groupId: string): Promise<Json[]> {
  const { results } = await env.DB.prepare(
    `SELECT gm.user_id, gm.role, gm.audience_label, gm.created_at,
            p.full_name, p.username, p.nid
     FROM group_members gm
     LEFT JOIN profiles p ON p.id = gm.user_id
     WHERE gm.group_id = ?
     ORDER BY gm.created_at, gm.user_id`,
  )
    .bind(groupId)
    .all();
  return ((results ?? []) as Json[]).map((row) => ({
    user_id: row.user_id,
    full_name: row.full_name ?? null,
    username: row.username ?? null,
    nid: row.nid ?? null,
    role: row.role,
    audience_label: row.audience_label ?? null,
    created_at: row.created_at,
  }));
}

async function groupDetailJson(
  env: Env,
  groupId: string,
  membership: GroupMembership,
): Promise<Json | null> {
  const group = await env.DB.prepare(
    "SELECT id, name, created_by, created_at, updated_at FROM groups WHERE id = ?",
  )
    .bind(groupId)
    .first();
  if (!group) return null;
  const g = group as Json;
  const labels = await getGroupLabels(env, groupId);
  const members = await getGroupMembers(env, groupId);
  return {
    id: g.id,
    name: g.name,
    created_by: g.created_by,
    role: membership.role,
    audience_label: membership.audienceLabel,
    member_count: members.length,
    labels,
    members,
    created_at: g.created_at,
    updated_at: g.updated_at,
  };
}

function parseStoredReminderOffsets(raw: unknown): number[] {
  if (typeof raw !== "string" || !raw.trim()) return [];
  try {
    return normalizeReminderOffsetsInput(JSON.parse(raw)) ?? [];
  } catch {
    return [];
  }
}

/** Strict validation for admin-sent offsets: array of positive integer minutes. */
function normalizeReminderOffsetsInput(raw: unknown): number[] | null {
  if (!Array.isArray(raw)) return null;
  const seen = new Set<number>();
  for (const item of raw) {
    if (typeof item !== "number" || !Number.isInteger(item) || item <= 0) {
      return null;
    }
    seen.add(item);
  }
  return [...seen].sort((a, b) => a - b);
}

function groupNoticeToJson(row: Json, recipientCount?: number): Json {
  const out: Json = {
    id: row.id,
    group_id: row.group_id,
    group_name: row.group_name ?? null,
    sender_id: row.sender_id,
    sender_username: row.sender_username ?? null,
    title: row.title,
    body: row.body,
    original_text: row.original_text ?? null,
    intended_audience: row.intended_audience ?? "",
    audience_label: row.audience_label ?? null,
    deadline: row.deadline ?? null,
    reminder_offsets: parseStoredReminderOffsets(row.reminder_offsets),
    send_to_all: Boolean(row.send_to_all),
    created_at: row.created_at,
    delivered_at: row.delivered_at ?? null,
  };
  if (recipientCount !== undefined) out.recipient_count = recipientCount;
  return out;
}

async function findConfiguredLabel(
  env: Env,
  groupId: string,
  label: string,
): Promise<string | null> {
  const row = await env.DB.prepare(
    "SELECT label FROM group_labels WHERE group_id = ? AND lower(label) = lower(?)",
  )
    .bind(groupId, label)
    .first();
  return row ? String((row as Json).label) : null;
}

async function getGroupNoticeWithCount(
  env: Env,
  noticeId: string,
): Promise<Json | null> {
  const row = await env.DB.prepare(
    `SELECT n.*, g.name AS group_name, p.username AS sender_username
     FROM group_notices n
     JOIN groups g ON g.id = n.group_id
     LEFT JOIN profiles p ON p.id = n.sender_id
     WHERE n.id = ?`,
  )
    .bind(noticeId)
    .first();
  if (!row) return null;
  const record = row as Json;
  // The count recorded at send time is authoritative. Older/imported rows
  // without a recorded count fall back to their durable delivery rows.
  let count = Number(record.recipient_count ?? 0);
  if (!Number.isFinite(count) || count <= 0) {
    const countRow = await env.DB.prepare(
      "SELECT COUNT(*) AS c FROM notice_deliveries WHERE notice_id = ?",
    )
      .bind(noticeId)
      .first();
    count = Number((countRow as Json | null)?.c ?? 0);
  }
  return groupNoticeToJson(record, count);
}

/* ------------------------------------------------------------------ */
/* push events + FCM HTTP v1                                          */
/* ------------------------------------------------------------------ */

type FcmServiceAccount = {
  project_id: string;
  client_email: string;
  private_key: string;
  token_uri?: string;
};

type PushEventInput = {
  id: string;
  type: "group_added" | "group_notice";
  userId: string;
  groupId: string;
  noticeId: string | null;
};

let fcmTokenCache: { key: string; token: string; expiresAt: number } | null =
  null;

function base64UrlEncodeBytes(bytes: Uint8Array): string {
  let binary = "";
  for (let i = 0; i < bytes.length; i++) {
    binary += String.fromCharCode(bytes[i]);
  }
  return btoa(binary)
    .replace(/\+/g, "-")
    .replace(/\//g, "_")
    .replace(/=+$/g, "");
}

function base64UrlEncodeString(value: string): string {
  return base64UrlEncodeBytes(new TextEncoder().encode(value));
}

function pemToDer(pem: string): Uint8Array {
  const cleaned = pem
    .replace(/-----BEGIN [^-]+-----/g, "")
    .replace(/-----END [^-]+-----/g, "")
    .replace(/\s+/g, "");
  const binary = atob(cleaned);
  const bytes = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i++) bytes[i] = binary.charCodeAt(i);
  return bytes;
}

function parseFcmServiceAccount(env: Env): FcmServiceAccount | null {
  const raw = env.FCM_SERVICE_ACCOUNT_JSON;
  if (!raw) return null;
  try {
    const parsed =
      typeof raw === "string" ? (JSON.parse(raw) as unknown) : (raw as unknown);
    if (!parsed || typeof parsed !== "object") return null;
    const sa = parsed as Record<string, unknown>;
    if (
      typeof sa.project_id !== "string" ||
      typeof sa.client_email !== "string" ||
      typeof sa.private_key !== "string"
    ) {
      return null;
    }
    return {
      project_id: sa.project_id,
      client_email: sa.client_email,
      private_key: sa.private_key,
      token_uri: typeof sa.token_uri === "string" ? sa.token_uri : undefined,
    };
  } catch {
    return null;
  }
}

async function getFcmAccessToken(sa: FcmServiceAccount): Promise<string> {
  const tokenUri = sa.token_uri || "https://oauth2.googleapis.com/token";
  const cacheKey = `${sa.client_email}|${sa.project_id}|${tokenUri}`;
  if (
    fcmTokenCache &&
    fcmTokenCache.key === cacheKey &&
    Date.now() < fcmTokenCache.expiresAt - 60_000
  ) {
    return fcmTokenCache.token;
  }
  const now = Math.floor(Date.now() / 1000);
  const header = base64UrlEncodeString(
    JSON.stringify({ alg: "RS256", typ: "JWT" }),
  );
  const claims = base64UrlEncodeString(
    JSON.stringify({
      iss: sa.client_email,
      scope: "https://www.googleapis.com/auth/firebase.messaging",
      aud: tokenUri,
      iat: now,
      exp: now + 3600,
    }),
  );
  const signingInput = `${header}.${claims}`;
  const key = await crypto.subtle.importKey(
    "pkcs8",
    pemToDer(sa.private_key),
    { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" },
    false,
    ["sign"],
  );
  const signature = new Uint8Array(
    await crypto.subtle.sign(
      "RSASSA-PKCS1-v1_5",
      key,
      new TextEncoder().encode(signingInput),
    ),
  );
  const assertion = `${signingInput}.${base64UrlEncodeBytes(signature)}`;
  const response = await fetch(tokenUri, {
    method: "POST",
    headers: { "Content-Type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({
      grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer",
      assertion,
    }).toString(),
  });
  if (!response.ok) {
    throw new Error(`FCM auth failed (${response.status})`);
  }
  const data = (await response.json()) as Json;
  const token =
    typeof data.access_token === "string" ? data.access_token : "";
  if (!token) throw new Error("FCM auth returned no access token");
  const expiresIn = Number(data.expires_in ?? 3600);
  fcmTokenCache = {
    key: cacheKey,
    token,
    expiresAt: Date.now() + Math.max(60, expiresIn) * 1000,
  };
  return token;
}

type FcmSendOutcome = {
  ok: boolean;
  invalidToken: boolean;
  error: string | null;
};

async function sendFcmMessage(
  env: Env,
  sa: FcmServiceAccount,
  accessToken: string,
  deviceToken: string,
  data: Record<string, string>,
): Promise<FcmSendOutcome> {
  const endpoint =
    env.FCM_ENDPOINT ||
    `https://fcm.googleapis.com/v1/projects/${encodeURIComponent(
      sa.project_id,
    )}/messages:send`;
  try {
    const response = await fetch(endpoint, {
      method: "POST",
      headers: {
        Authorization: `Bearer ${accessToken}`,
        "Content-Type": "application/json",
      },
      // Data-only high-priority message: the Android client fetches notice
      // details from the authenticated API, so notice text never travels in
      // the FCM payload.
      body: JSON.stringify({
        message: {
          token: deviceToken,
          data,
          android: { priority: "high" },
        },
      }),
    });
    if (response.ok) return { ok: true, invalidToken: false, error: null };
    const text = await response.text().catch(() => "");
    const invalidToken =
      response.status === 404 ||
      (response.status === 400 &&
        /UNREGISTERED|INVALID_ARGUMENT|registration token/i.test(text));
    return {
      ok: false,
      invalidToken,
      error: `FCM ${response.status}`,
    };
  } catch (e) {
    return {
      ok: false,
      invalidToken: false,
      error: String((e as Error)?.message ?? e).slice(0, 200),
    };
  }
}

async function dispatchPushEvents(
  env: Env,
  events: PushEventInput[],
): Promise<void> {
  if (events.length === 0) return;
  const attemptAt = new Date().toISOString();
  const sa = parseFcmServiceAccount(env);
  if (!sa) {
    await env.DB.batch(
      events.map((event) =>
        env.DB.prepare(
          `UPDATE push_events
           SET status = 'not_configured', last_attempt_at = ?, error = ?
           WHERE id = ?`,
        ).bind(attemptAt, "FCM is not configured", event.id),
      ),
    );
    return;
  }

  let accessToken: string;
  try {
    accessToken = await getFcmAccessToken(sa);
  } catch (e) {
    const message = String((e as Error)?.message ?? e).slice(0, 200);
    await env.DB.batch(
      events.map((event) =>
        env.DB.prepare(
          `UPDATE push_events
           SET status = 'failed', attempts = attempts + 1,
               last_attempt_at = ?, error = ?
           WHERE id = ?`,
        ).bind(attemptAt, message, event.id),
      ),
    );
    return;
  }

  for (const event of events) {
    const { results } = await env.DB.prepare(
      "SELECT token FROM device_tokens WHERE user_id = ?",
    )
      .bind(event.userId)
      .all();
    const tokens = ((results ?? []) as Json[])
      .map((row) => String(row.token))
      .filter((token) => token.length > 0);
    if (tokens.length === 0) {
      await env.DB.prepare(
        `UPDATE push_events
         SET status = 'no_token', attempts = attempts + 1,
             last_attempt_at = ?, error = NULL
         WHERE id = ?`,
      )
        .bind(attemptAt, event.id)
        .run();
      continue;
    }

    // Identifiers only: no notice or group text travels in the FCM payload.
    // The Android client fetches authenticated data before showing an alert.
    const data: Record<string, string> = {
      event_id: event.id,
      type: event.type,
      group_id: event.groupId,
    };
    if (event.noticeId) data.notice_id = event.noticeId;

    let sent = 0;
    let lastError: string | null = null;
    for (const token of tokens) {
      const outcome = await sendFcmMessage(
        env,
        sa,
        accessToken,
        token,
        data,
      );
      if (outcome.ok) {
        sent += 1;
      } else {
        lastError = outcome.error;
        if (outcome.invalidToken) {
          await env.DB.prepare("DELETE FROM device_tokens WHERE token = ?")
            .bind(token)
            .run();
        }
      }
    }
    const now = new Date().toISOString();
    if (sent > 0) {
      await env.DB.prepare(
        `UPDATE push_events
         SET status = 'sent', attempts = attempts + 1,
             last_attempt_at = ?, sent_at = ?, error = ?
         WHERE id = ?`,
      )
        .bind(now, now, lastError, event.id)
        .run();
    } else {
      await env.DB.prepare(
        `UPDATE push_events
         SET status = 'failed', attempts = attempts + 1,
             last_attempt_at = ?, error = ?
         WHERE id = ?`,
      )
        .bind(now, lastError, event.id)
        .run();
    }
  }
}

/**
 * Persists push events first, then attempts FCM delivery only for events that
 * were newly inserted (stable ids make retries idempotent). Delivery failures
 * are recorded on the event and never fail the underlying API request.
 */
async function persistAndDispatchPushEvents(
  env: Env,
  events: PushEventInput[],
): Promise<void> {
  if (events.length === 0) return;
  const now = new Date().toISOString();
  try {
    const results = await env.DB.batch(
      events.map((event) =>
        env.DB.prepare(
          `INSERT OR IGNORE INTO push_events
             (id, type, user_id, group_id, notice_id, created_at, status)
           VALUES (?, ?, ?, ?, ?, ?, 'pending')`,
        ).bind(
          event.id,
          event.type,
          event.userId,
          event.groupId,
          event.noticeId,
          now,
        ),
      ),
    );
    const fresh = events.filter((_, index) => {
      const meta = (results?.[index] as { meta?: { changes?: number } } | undefined)
        ?.meta;
      return Number(meta?.changes ?? 0) > 0;
    });
    if (fresh.length > 0) {
      await dispatchPushEvents(env, fresh);
    }
  } catch {
    // Push bookkeeping must never block membership changes or notice sends.
  }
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

  // Supabase issues role="authenticated" for signed-in users; reject anon or
  // service_role tokens even if they somehow share the audience/subject.
  if (payload.role !== "authenticated") {
    throw new Error("JWT role is not authenticated");
  }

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

/**
 * True if the caller is a rep who may publish/edit in (classId, sectionId).
 * A class-wide target (sectionId === null) requires a class-wide rep
 * (m.sectionId === null); a section rep may only target their own section.
 */
function isRepFor(
  memberships: Membership[],
  classId: string,
  sectionId: string | null,
): boolean {
  return memberships.some(
    (m) =>
      m.role === "rep" &&
      m.classId === classId &&
      (m.sectionId === null || m.sectionId === sectionId),
  );
}

/**
 * Decodes a URL path segment, returning null for malformed percent-encoding
 * instead of throwing a 500 from decodeURIComponent.
 */
function decodePathSegment(value: string): string | null {
  try {
    return decodeURIComponent(value);
  } catch {
    return null;
  }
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

    if (method === "GET" && path === "/.well-known/assetlinks.json") {
      return json([{
        relation: ["delegate_permission/common.handle_all_urls"],
        target: {
          namespace: "android_app", package_name: "app.noticesync",
          sha256_cert_fingerprints: ["12:45:2E:C9:46:8D:8F:4D:D1:EB:C2:90:AE:E4:09:DD:37:AD:21:5F:69:4E:93:A8:D8:73:26:F3:39:AB:C4:C0"],
        },
      }]);
    }

    // Scanners with embedded browsers may bypass Android App Links.
    // Keep the capability in the URL fragment, out of HTTP access logs.
    if (method === "GET" && path === "/join") {
      return new Response(`<!doctype html><meta name="viewport" content="width=device-width,initial-scale=1">
        <title>NoticeSync group invite</title>
        <style>body{font:18px system-ui;color:#172d39;background:#edf6f5;margin:15vh auto;padding:24px;max-width:420px}
        a{display:inline-block;background:#146458;color:white;padding:14px 22px;border-radius:30px;text-decoration:none}</style>
        <strong>NoticeSync</strong><h1>Group invitation</h1>
        <p>Open this invite in NoticeSync to review the group before joining.</p>
        <a id="open">Open NoticeSync</a>
        <p>Already have a screenshot? In Groups, select the QR scanner and choose the image.</p>
        <script>const code=location.hash.slice(1), link=document.getElementById('open');
        if(/^[a-f0-9]{32}$/.test(code))link.href='intent://join/'+code+'#Intent;scheme=noticesync;package=app.noticesync;end';
        else link.textContent='Invalid invite';</script>`, {
        headers: {
          "Content-Type": "text/html; charset=utf-8",
          "Referrer-Policy": "no-referrer",
          "Cache-Control": "no-store",
        },
      });
    }

    const invite = path.match(/^\/groups\/([^/]+)\/invite(\/regenerate)?$/);
    if (method === "POST" && (invite || path === "/invites/preview" || path === "/invites/join")) {
      let userId: string;
      try {
        userId = await authenticatedUserId(request, env);
      } catch {
        return error("Sign in to use this invitation.", 401);
      }
      if (invite) {
        const groupId = decodePathSegment(invite[1]);
        if (groupId === null) return error("group not found", 404);
        // Never rotate on a normal read, including concurrent first opens.
        const row = await env.DB.prepare(
          `INSERT INTO group_invites (group_id, code)
           SELECT group_id, ? FROM group_members WHERE group_id=? AND user_id=? AND role='admin'
           ON CONFLICT(group_id) DO UPDATE SET code =
             CASE WHEN ?=1 THEN excluded.code ELSE group_invites.code END
           RETURNING code`,
        ).bind(crypto.randomUUID().replaceAll("-", ""), groupId, userId, invite[2] ? 1 : 0)
          .first<{code: string}>();
        if (!row) return error("Only a group admin can manage the QR code.", 403);
        return Response.json(row, { headers: { "Cache-Control": "no-store" } });
      }

      const body = await request.json<{code?: unknown}>().catch(() => null);
      const code = body?.code;
      if (typeof code !== "string" || !/^[a-f0-9]{32}$/.test(code)) {
        return error("Invalid group QR code.");
      }
      const group = await env.DB.prepare(
        "SELECT g.id, g.name FROM group_invites i JOIN groups g ON g.id=i.group_id WHERE i.code=?",
      ).bind(code).first<{id:string;name:string}>();
      const revoked = () => error("This QR code is no longer valid. Ask the admin for a new one.", 410);
      if (!group) return revoked();
      if (path === "/invites/preview") {
        const member = await getGroupMembership(env, group.id, userId);
        return Response.json(
          { ...group, member: !!member, already_member: !!member },
          { headers: { "Cache-Control": "no-store" } },
        );
      }
      // Recheck at write time. A stale preview cannot authorize a join.
      const now = new Date().toISOString();
      const result = await env.DB.prepare(
        `INSERT INTO group_members(group_id,user_id,role,audience_label,created_at,updated_at)
         SELECT group_id, ?, 'member', NULL, ?, ? FROM group_invites
         WHERE code=? AND group_id=? AND EXISTS(SELECT 1 FROM profiles WHERE id=?)
         ON CONFLICT(group_id,user_id) DO NOTHING`,
      ).bind(userId, now, now, code, group.id, userId).run();
      if (!result.meta.changes) {
        if (!await env.DB.prepare("SELECT 1 FROM group_invites WHERE code=?").bind(code).first()) return revoked();
        if (!await getGroupMembership(env, group.id, userId)) return error("Complete your profile before joining.", 409);
      }
      return Response.json(
        { ...group, member: true, already_member: !result.meta.changes },
        { headers: { "Cache-Control": "no-store" } },
      );
    }

    /* Phase 0 health endpoint (preserved). */
    if (path === "/health" && method === "GET") {
      return json({ status: "ok", service: "noticesync" });
    }

    /* Public app update metadata. Points only at a publicly released signed
       APK; see api/README.md before editing api/src/release-metadata.json. */
    if (path === "/app-version" && method === "GET") {
      return json(
        {
          latestVersionCode: releaseMetadata.latestVersionCode,
          versionName: releaseMetadata.versionName,
          releaseNotes: releaseMetadata.releaseNotes,
          releaseUrl: releaseMetadata.releaseUrl,
          assetUrl: releaseMetadata.assetUrl,
        },
        200,
      );
    }

    /* -------------------------------------------------------------- */
    /*  Device tokens — authenticated FCM registration lifecycle      */
    /* -------------------------------------------------------------- */
    if (path === "/device-tokens" && method === "POST") {
      let userId: string;
      try {
        userId = await authenticatedUserId(request, env);
      } catch (e) {
        return error("Sign in to continue.", 401);
      }
      let body: Json;
      try {
        body = (await request.json()) as Json;
      } catch {
        return error("invalid JSON body", 400);
      }
      let token: string;
      try {
        token = requireField(body, "token").trim();
      } catch (e) {
        return error(String(e?.message ?? e), 400);
      }
      if (token.length > 4096) return error("token too long", 400);
      const platformRaw =
        typeof body.platform === "string" ? body.platform.trim().toLowerCase() : "android";
      const platform = platformRaw || "android";
      if (platform !== "android" && platform !== "ios") {
        return error("invalid platform", 400);
      }
      const now = new Date().toISOString();
      // The token is the primary key: registering the same install under a
      // different signed-in account reassigns it to that account.
      await env.DB.prepare(
        `INSERT INTO device_tokens
           (token, user_id, platform, created_at, updated_at, last_seen_at)
         VALUES (?, ?, ?, ?, ?, ?)
         ON CONFLICT(token) DO UPDATE SET
           user_id = excluded.user_id,
           platform = excluded.platform,
           updated_at = excluded.updated_at,
           last_seen_at = excluded.last_seen_at`,
      )
        .bind(token, userId, platform, now, now, now)
        .run();
      return json({ ok: true, platform }, 200);
    }

    if (path === "/device-tokens" && method === "DELETE") {
      let userId: string;
      try {
        userId = await authenticatedUserId(request, env);
      } catch (e) {
        return error("Sign in to continue.", 401);
      }
      const token = (url.searchParams.get("token") ?? "").trim();
      if (!token) return error("missing required query parameter: token", 400);
      const result = await env.DB.prepare(
        "DELETE FROM device_tokens WHERE token = ? AND user_id = ?",
      )
        .bind(token, userId)
        .run();
      return json(
        { ok: true, removed: Number(result.meta?.changes ?? 0) > 0 },
        200,
      );
    }

    /* -------------------------------------------------------------- */
    /*  GET /me  —  return the caller's profile (or 404 if none yet)  */
    /* -------------------------------------------------------------- */
    if (path === "/me" && method === "GET") {
      let userId: string;
      try {
        userId = await authenticatedUserId(request, env);
      } catch (e) {
        return error("Sign in to continue.", 401);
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

      // Existing accounts receive a permanent public NID on first read.
      const profileRow = await ensureProfileNid(env, userId, result as Json);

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
            ...profileRowToJson(profileRow),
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
        return error("Sign in to continue.", 401);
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
      let group: NormalizedProfileGroup;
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
        group = normalizeProfileGroupInput(body);
        if ("roll_number" in body && body.roll_number !== null && body.roll_number !== undefined) {
          rollNumber = String(body.roll_number) || null;
        }
        if ("erp_number" in body && body.erp_number !== null && body.erp_number !== undefined) {
          erpNumber = String(body.erp_number) || null;
        }
      } catch (e) {
        return error(String(e?.message ?? e), 400);
      }

      // Enforce case-insensitive username uniqueness. The unique indexes on
      // profiles are the final guard against concurrent requests.
      const existing = await env.DB.prepare(
        "SELECT id FROM profiles WHERE lower(username) = lower(?) AND id != ?",
      )
        .bind(username, userId)
        .first();
      if (existing) {
        return error("username is already taken", 409);
      }

      // Upsert the profile. New users are assigned the student role. The
      // public NID is generated server-side and is never taken from the request
      // body; an existing account's NID is never changed by a profile update.
      const now = new Date().toISOString();
      const currentRow = await env.DB.prepare(
        "SELECT * FROM profiles WHERE id = ?",
      )
        .bind(userId)
        .first();
      const existingRow = currentRow ? (currentRow as Json) : null;
      const existingNid = typeof existingRow?.nid === "string"
        ? existingRow.nid.trim()
        : "";
      let reservedNid: string | null = null;
      let nidToAssign: string | null = null;
      try {
        if (!existingRow) {
          reservedNid = await allocateNid(env, userId);
          await env.DB.prepare(
            `INSERT INTO profiles (
              id, full_name, username, college, course_branch, batch_year,
              semester, section, lab_group, group_type, group_value,
              roll_number, erp_number, role, nid, created_at, updated_at
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'student', ?, ?, ?)`,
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
              group.labGroup,
              group.type,
              group.value,
              rollNumber,
              erpNumber,
              reservedNid,
              now,
              now,
            )
            .run();
        } else if (!existingNid) {
          nidToAssign = await allocateNid(env, userId);
          await env.DB.prepare(
            `UPDATE profiles SET
              full_name = ?, username = ?, college = ?, course_branch = ?,
              batch_year = ?, semester = ?, section = ?, lab_group = ?,
              group_type = ?, group_value = ?,
              roll_number = ?, erp_number = ?, updated_at = ?,
              nid = CASE WHEN nid IS NULL OR nid = '' THEN ? ELSE nid END
             WHERE id = ?`,
          )
            .bind(
              fullName,
              username,
              college,
              courseBranch,
              batchYear,
              semester,
              section,
              group.labGroup,
              group.type,
              group.value,
              rollNumber,
              erpNumber,
              now,
              nidToAssign,
              userId,
            )
            .run();
        } else {
          await env.DB.prepare(
            `UPDATE profiles SET
              full_name = ?, username = ?, college = ?, course_branch = ?,
              batch_year = ?, semester = ?, section = ?, lab_group = ?,
              group_type = ?, group_value = ?,
              roll_number = ?, erp_number = ?, updated_at = ?
             WHERE id = ?`,
          )
            .bind(
              fullName,
              username,
              college,
              courseBranch,
              batchYear,
              semester,
              section,
              group.labGroup,
              group.type,
              group.value,
              rollNumber,
              erpNumber,
              now,
              userId,
            )
            .run();
        }
      } catch (e) {
        if (reservedNid) await releaseUnusedNid(env, reservedNid, userId);
        if (nidToAssign) await releaseUnusedNid(env, nidToAssign, userId);
        if (isUniqueConstraintError(e)) {
          return error("username is already taken", 409);
        }
        throw e;
      }

      const row = await env.DB.prepare("SELECT * FROM profiles WHERE id = ?")
        .bind(userId)
        .first();
      let profileRow = row as Json;
      // If a concurrent request won the NID assignment, discard our unused
      // reservation; ensureProfileNid also lazily fills a missing NID.
      if (nidToAssign && profileRow.nid !== nidToAssign) {
        await releaseUnusedNid(env, nidToAssign, userId);
      }
      profileRow = await ensureProfileNid(env, userId, profileRow);
      return json({ profile: profileRowToJson(profileRow) });
    }

    /* -------------------------------------------------------------- */
    /*  GET /notices  —  list notices the caller is eligible to read  */
    /* -------------------------------------------------------------- */
    if (path === "/notices" && method === "GET") {
      let userId: string;
      try {
        userId = await authenticatedUserId(request, env);
      } catch (e) {
        return error("Sign in to continue.", 401);
      }

      const memberships = await getMemberships(env, userId);
      // SQL visibility mirrors canAccess(): a class-wide membership
      // (section_id IS NULL) can read every section-scoped notice in the class.
      const { results } = await env.DB.prepare(
        `SELECT DISTINCT n.*
         FROM notices n
         JOIN class_memberships m
           ON m.user_id = ? AND m.class_id = n.class_id
         WHERE n.audience = 'class'
            OR n.section_id IS NULL
            OR m.section_id IS NULL
            OR m.section_id = n.section_id
         ORDER BY n.created_at DESC`,
      )
        .bind(userId)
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
        return error("Sign in to continue.", 401);
      }
    const noticeId = noticeMatch[1];

      const memberships = await getMemberships(env, userId);
      const result = await env.DB.prepare(
        `SELECT n.*
         FROM notices n
         JOIN class_memberships m
           ON m.user_id = ? AND m.class_id = n.class_id
         WHERE n.id = ?
           AND (
             n.audience = 'class'
             OR n.section_id IS NULL
             OR m.section_id IS NULL
             OR m.section_id = n.section_id
           )`,
      )
        .bind(userId, noticeId)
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
        return error("Sign in to continue.", 401);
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
        return error("Sign in to continue.", 401);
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

    /* -------------------------------------------------------------- */
    /*  Groups — lightweight groups, membership, labels, sending      */
    /* -------------------------------------------------------------- */

    if (path === "/groups" && method === "GET") {
      let userId: string;
      try {
        userId = await authenticatedUserId(request, env);
      } catch (e) {
        return error("Sign in to continue.", 401);
      }
      const { results } = await env.DB.prepare(
        `SELECT g.id, g.name, g.created_by, g.created_at, g.updated_at,
                gm.role AS my_role, gm.audience_label AS my_audience_label,
                (SELECT COUNT(*) FROM group_members gm2 WHERE gm2.group_id = g.id) AS member_count
         FROM groups g
         JOIN group_members gm ON gm.group_id = g.id AND gm.user_id = ?
         ORDER BY g.created_at DESC`,
      )
        .bind(userId)
        .all();
      const rows = (results ?? []) as Json[];
      const groups = [];
      for (const row of rows) {
        groups.push({
          id: row.id,
          name: row.name,
          created_by: row.created_by,
          role: row.my_role,
          audience_label: row.my_audience_label ?? null,
          member_count: Number(row.member_count ?? 0),
          labels: await getGroupLabels(env, String(row.id)),
          created_at: row.created_at,
          updated_at: row.updated_at,
        });
      }
      return json({ groups }, 200);
    }

    if (path === "/groups" && method === "POST") {
      let userId: string;
      try {
        userId = await authenticatedUserId(request, env);
      } catch (e) {
        return error("Sign in to continue.", 401);
      }
      let body: Json;
      try {
        body = (await request.json()) as Json;
      } catch {
        return error("invalid JSON body", 400);
      }
      let name: string;
      try {
        name = requireField(body, "name").trim();
      } catch (e) {
        return error(String(e?.message ?? e), 400);
      }
      if (name.length < 1 || name.length > 100) {
        return error("group name must be between 1 and 100 characters", 400);
      }
      const id = crypto.randomUUID();
      const now = new Date().toISOString();
      await env.DB.batch([
        env.DB.prepare(
          "INSERT INTO groups (id, name, created_by, created_at, updated_at) VALUES (?, ?, ?, ?, ?)",
        ).bind(id, name, userId, now, now),
        env.DB.prepare(
          `INSERT INTO group_members (group_id, user_id, role, audience_label, created_at, updated_at)
           VALUES (?, ?, 'admin', NULL, ?, ?)`,
        ).bind(id, userId, now, now),
      ]);
      const detail = await groupDetailJson(env, id, {
        role: "admin",
        audienceLabel: null,
      });
      return json({ group: detail }, 200);
    }

    const groupDetailMatch = path.match(/^\/groups\/([^\/]+)$/);
    if (groupDetailMatch && method === "GET") {
      let userId: string;
      try {
        userId = await authenticatedUserId(request, env);
      } catch (e) {
        return error("Sign in to continue.", 401);
      }
      const groupId = decodePathSegment(groupDetailMatch[1]);
      if (groupId === null) return error("group not found", 404);
      const groupExists = await env.DB.prepare(
        "SELECT id FROM groups WHERE id = ?",
      )
        .bind(groupId)
        .first();
      if (!groupExists) return error("group not found", 404);
      const membership = await getGroupMembership(env, groupId, userId);
      if (!membership) return error("not a member of this group", 403);
      const detail = await groupDetailJson(env, groupId, membership);
      return json({ group: detail }, 200);
    }

    const groupMembersMatch = path.match(/^\/groups\/([^\/]+)\/members$/);
    if (groupMembersMatch && method === "POST") {
      let userId: string;
      try {
        userId = await authenticatedUserId(request, env);
      } catch (e) {
        return error("Sign in to continue.", 401);
      }
      const groupId = decodePathSegment(groupMembersMatch[1]);
      if (groupId === null) return error("group not found", 404);
      const groupExists = await env.DB.prepare(
        "SELECT id, name FROM groups WHERE id = ?",
      )
        .bind(groupId)
        .first();
      if (!groupExists) return error("group not found", 404);
      const membership = await getGroupMembership(env, groupId, userId);
      if (!membership) return error("not a member of this group", 403);
      if (membership.role !== "admin") {
        return error("admin role required", 403);
      }

      let body: Json;
      try {
        body = (await request.json()) as Json;
      } catch {
        return error("invalid JSON body", 400);
      }
      let identifier: string;
      try {
        identifier = requireField(body, "identifier").trim();
      } catch (e) {
        return error(String(e?.message ?? e), 400);
      }
      let target: Json | null = null;
      if (identifier.startsWith("@")) {
        const username = identifier.slice(1).trim();
        if (!username) return error("missing username after @", 400);
        const row = await env.DB.prepare(
          "SELECT id, full_name, username, nid FROM profiles WHERE lower(username) = lower(?)",
        )
          .bind(username)
          .first();
        target = row ? (row as Json) : null;
      } else {
        const row = await env.DB.prepare(
          "SELECT id, full_name, username, nid FROM profiles WHERE upper(nid) = upper(?)",
        )
          .bind(identifier)
          .first();
        target = row ? (row as Json) : null;
      }
      if (!target) {
        return error("no account matches that @username or NID", 404);
      }
      const targetId = String(target.id);
      const already = await env.DB.prepare(
        "SELECT 1 AS present FROM group_members WHERE group_id = ? AND user_id = ?",
      )
        .bind(groupId, targetId)
        .first();
      if (already) return error("user is already a member of this group", 409);

      const now = new Date().toISOString();
      await env.DB.prepare(
        `INSERT INTO group_members (group_id, user_id, role, audience_label, created_at, updated_at)
         VALUES (?, ?, 'member', NULL, ?, ?)`,
      )
        .bind(groupId, targetId, now, now)
        .run();
      // Only a newly added membership emits this event; re-adding an existing
      // member returns 409 above. Persisted before any FCM attempt.
      await persistAndDispatchPushEvents(env, [
        {
          id: `group-added:${groupId}:${targetId}`,
          type: "group_added",
          userId: targetId,
          groupId,
          noticeId: null,
        },
      ]);
      const members = await getGroupMembers(env, groupId);
      const member = members.find((m) => String(m.user_id) === targetId) ?? null;
      const detail = await groupDetailJson(env, groupId, membership);
      return json({ member, group: detail }, 200);
    }

    const groupMemberMatch = path.match(/^\/groups\/([^\/]+)\/members\/([^\/]+)$/);
    if (groupMemberMatch && method === "PUT") {
      let userId: string;
      try {
        userId = await authenticatedUserId(request, env);
      } catch (e) {
        return error("Sign in to continue.", 401);
      }
      const groupId = decodePathSegment(groupMemberMatch[1]);
      const targetId = decodePathSegment(groupMemberMatch[2]);
      if (groupId === null || targetId === null) {
        return error("member not found", 404);
      }
      const groupExists = await env.DB.prepare(
        "SELECT id FROM groups WHERE id = ?",
      )
        .bind(groupId)
        .first();
      if (!groupExists) return error("group not found", 404);
      const membership = await getGroupMembership(env, groupId, userId);
      if (!membership) return error("not a member of this group", 403);
      if (membership.role !== "admin") {
        return error("admin role required", 403);
      }
      let body: Json;
      try {
        body = (await request.json()) as Json;
      } catch {
        return error("invalid JSON body", 400);
      }
      const targetRow = await env.DB.prepare(
        "SELECT role, audience_label FROM group_members WHERE group_id = ? AND user_id = ?",
      )
        .bind(groupId, targetId)
        .first();
      if (!targetRow) return error("member not found", 404);
      const target = targetRow as Json;
      let nextRole = String(target.role);
      if ("role" in body && body.role !== undefined) {
        const role = String(body.role);
        if (role !== "admin" && role !== "member") {
          return error("invalid role", 400);
        }
        if (target.role === "admin" && role === "member") {
          const countRow = await env.DB.prepare(
            "SELECT COUNT(*) AS c FROM group_members WHERE group_id = ? AND role = 'admin'",
          )
            .bind(groupId)
            .first();
          const adminCount = Number((countRow as Json | null)?.c ?? 0);
          if (adminCount <= 1) {
            return error("group must keep at least one admin", 400);
          }
        }
        nextRole = role;
      }
      let nextAudience: string | null =
        target.audience_label == null ? null : String(target.audience_label);
      if ("audience_label" in body) {
        const raw = body.audience_label;
        if (raw == null || String(raw).trim() === "") {
          nextAudience = null;
        } else {
          const canonical = await findConfiguredLabel(
            env,
            groupId,
            String(raw).trim(),
          );
          if (!canonical) {
            return error("audience label is not configured for this group", 400);
          }
          nextAudience = canonical;
        }
      }
      const now = new Date().toISOString();
      await env.DB.prepare(
        `UPDATE group_members
         SET role = ?, audience_label = ?, updated_at = ?
         WHERE group_id = ? AND user_id = ?`,
      )
        .bind(nextRole, nextAudience, now, groupId, targetId)
        .run();
      const members = await getGroupMembers(env, groupId);
      const member = members.find((m) => String(m.user_id) === targetId) ?? null;
      return json({ member }, 200);
    }

    const groupLabelsMatch = path.match(/^\/groups\/([^\/]+)\/labels$/);
    if (groupLabelsMatch && (method === "PUT" || method === "DELETE")) {
      let userId: string;
      try {
        userId = await authenticatedUserId(request, env);
      } catch (e) {
        return error("Sign in to continue.", 401);
      }
      const groupId = decodePathSegment(groupLabelsMatch[1]);
      if (groupId === null) return error("group not found", 404);
      const groupExists = await env.DB.prepare(
        "SELECT id FROM groups WHERE id = ?",
      )
        .bind(groupId)
        .first();
      if (!groupExists) return error("group not found", 404);
      const membership = await getGroupMembership(env, groupId, userId);
      if (!membership) return error("not a member of this group", 403);
      if (membership.role !== "admin") {
        return error("admin role required", 403);
      }
      const now = new Date().toISOString();

      if (method === "DELETE") {
        const label = (url.searchParams.get("label") ?? "").trim();
        if (!label) return error("missing required query parameter: label", 400);
        const existing = await env.DB.prepare(
          "SELECT id, label FROM group_labels WHERE group_id = ? AND lower(label) = lower(?)",
        )
          .bind(groupId, label)
          .first();
        if (!existing) return error("audience label not found", 404);
        const existingRow = existing as Json;
        await env.DB.batch([
          env.DB.prepare(
            `UPDATE group_members SET audience_label = NULL, updated_at = ?
             WHERE group_id = ? AND lower(audience_label) = lower(?)`,
          ).bind(now, groupId, String(existingRow.label)),
          env.DB.prepare("DELETE FROM group_labels WHERE id = ?").bind(
            existingRow.id,
          ),
        ]);
        return json({ labels: await getGroupLabels(env, groupId) }, 200);
      }

      let body: Json;
      try {
        body = (await request.json()) as Json;
      } catch {
        return error("invalid JSON body", 400);
      }
      let label: string;
      try {
        label = requireField(body, "label").trim();
      } catch (e) {
        return error(String(e?.message ?? e), 400);
      }
      if (label.length < 1 || label.length > 100) {
        return error("audience label must be between 1 and 100 characters", 400);
      }
      let aliases: string[] = [];
      if ("aliases" in body && body.aliases != null) {
        if (!Array.isArray(body.aliases)) {
          return error("aliases must be an array of strings", 400);
        }
        const seen = new Set<string>();
        for (const item of body.aliases) {
          const alias = String(item).trim();
          if (!alias) continue;
          const key = alias.toLowerCase();
          if (key === label.toLowerCase() || seen.has(key)) continue;
          seen.add(key);
          aliases.push(alias);
        }
        if (aliases.length > 30) {
          return error("too many aliases (maximum 30)", 400);
        }
      }
      const aliasesJson = JSON.stringify(aliases);
      const previousRaw = body.previous_label;
      const previousLabel =
        previousRaw == null ? "" : String(previousRaw).trim();

      if (previousLabel) {
        const existing = await env.DB.prepare(
          "SELECT id, label FROM group_labels WHERE group_id = ? AND lower(label) = lower(?)",
        )
          .bind(groupId, previousLabel)
          .first();
        if (!existing) return error("audience label not found", 404);
        const existingRow = existing as Json;
        const collision = await env.DB.prepare(
          "SELECT id FROM group_labels WHERE group_id = ? AND lower(label) = lower(?) AND id != ?",
        )
          .bind(groupId, label, existingRow.id)
          .first();
        if (collision) return error("audience label already exists", 409);
        try {
          await env.DB.batch([
            env.DB.prepare(
              "UPDATE group_labels SET label = ?, aliases_json = ?, updated_at = ? WHERE id = ?",
            ).bind(label, aliasesJson, now, existingRow.id),
            env.DB.prepare(
              `UPDATE group_members SET audience_label = ?, updated_at = ?
               WHERE group_id = ? AND lower(audience_label) = lower(?)`,
            ).bind(label, now, groupId, String(existingRow.label)),
          ]);
        } catch (e) {
          if (isUniqueConstraintError(e)) {
            return error("audience label already exists", 409);
          }
          throw e;
        }
      } else {
        const existing = await env.DB.prepare(
          "SELECT id FROM group_labels WHERE group_id = ? AND lower(label) = lower(?)",
        )
          .bind(groupId, label)
          .first();
        if (existing) return error("audience label already exists", 409);
        try {
          await env.DB.prepare(
            `INSERT INTO group_labels (id, group_id, label, aliases_json, created_at, updated_at)
             VALUES (?, ?, ?, ?, ?, ?)`,
          )
            .bind(crypto.randomUUID(), groupId, label, aliasesJson, now, now)
            .run();
        } catch (e) {
          if (isUniqueConstraintError(e)) {
            return error("audience label already exists", 409);
          }
          throw e;
        }
      }
      return json({ labels: await getGroupLabels(env, groupId) }, 200);
    }

    const groupHistoryMatch = path.match(/^\/groups\/([^\/]+)\/history$/);
    if (groupHistoryMatch && method === "GET") {
      let userId: string;
      try {
        userId = await authenticatedUserId(request, env);
      } catch (e) {
        return error("Sign in to continue.", 401);
      }
      const groupId = decodePathSegment(groupHistoryMatch[1]);
      if (groupId === null) return error("group not found", 404);
      const groupExists = await env.DB.prepare(
        "SELECT id FROM groups WHERE id = ?",
      )
        .bind(groupId)
        .first();
      if (!groupExists) return error("group not found", 404);
      const membership = await getGroupMembership(env, groupId, userId);
      if (!membership) return error("not a member of this group", 403);
      if (membership.role !== "admin") {
        return error("admin role required", 403);
      }
      const { results } = await env.DB.prepare(
        `SELECT n.id, n.group_id, g.name AS group_name, n.sender_id,
                p.username AS sender_username, n.title, n.intended_audience,
                n.audience_label, n.deadline, n.reminder_offsets, n.send_to_all,
                n.created_at, n.recipient_count
         FROM group_notices n
         JOIN groups g ON g.id = n.group_id
         LEFT JOIN profiles p ON p.id = n.sender_id
         WHERE n.group_id = ? AND n.sender_id = ?
         ORDER BY n.created_at DESC, n.id DESC`,
      )
        .bind(groupId, userId)
        .all();
      const notices = ((results ?? []) as Json[]).map((row) => {
        const sendToAll = Boolean(row.send_to_all);
        return {
          id: row.id,
          group_id: row.group_id,
          group_name: row.group_name,
          sender_id: row.sender_id,
          sender_username: row.sender_username ?? null,
          title: row.title,
          intended_audience: row.intended_audience ?? "",
          audience_label: sendToAll ? null : (row.audience_label ?? null),
          deadline: row.deadline ?? null,
          reminder_offsets: parseStoredReminderOffsets(row.reminder_offsets),
          send_to_all: sendToAll,
          created_at: row.created_at,
          recipient_count: Number(row.recipient_count ?? 0),
        };
      });
      return json({ notices }, 200);
    }

    const groupHistoryDetailMatch = path.match(
      /^\/groups\/([^\/]+)\/history\/([^\/]+)$/,
    );
    if (groupHistoryDetailMatch && method === "GET") {
      let userId: string;
      try {
        userId = await authenticatedUserId(request, env);
      } catch (e) {
        return error("Sign in to continue.", 401);
      }
      const groupId = decodePathSegment(groupHistoryDetailMatch[1]);
      const noticeId = decodePathSegment(groupHistoryDetailMatch[2]);
      if (groupId === null || noticeId === null) {
        return error("not found", 404);
      }
      const groupExists = await env.DB.prepare(
        "SELECT id FROM groups WHERE id = ?",
      )
        .bind(groupId)
        .first();
      if (!groupExists) return error("group not found", 404);
      const membership = await getGroupMembership(env, groupId, userId);
      if (!membership) return error("not a member of this group", 403);
      if (membership.role !== "admin") {
        return error("admin role required", 403);
      }
      const row = await env.DB.prepare(
        `SELECT n.*, g.name AS group_name, p.username AS sender_username
         FROM group_notices n
         JOIN groups g ON g.id = n.group_id
         LEFT JOIN profiles p ON p.id = n.sender_id
         WHERE n.id = ? AND n.group_id = ? AND n.sender_id = ?`,
      )
        .bind(noticeId, groupId, userId)
        .first();
      if (!row) return error("not found", 404);
      const record = row as Json;
      return json(
        {
          notice: groupNoticeToJson(
            record,
            Number(record.recipient_count ?? 0),
          ),
        },
        200,
      );
    }

    const groupNoticesMatch = path.match(/^\/groups\/([^\/]+)\/notices$/);
    if (groupNoticesMatch && method === "POST") {
      let userId: string;
      try {
        userId = await authenticatedUserId(request, env);
      } catch (e) {
        return error("Sign in to continue.", 401);
      }
      const groupId = decodePathSegment(groupNoticesMatch[1]);
      if (groupId === null) return error("group not found", 404);
      const groupExists = await env.DB.prepare(
        "SELECT id, name FROM groups WHERE id = ?",
      )
        .bind(groupId)
        .first();
      if (!groupExists) return error("group not found", 404);
      const membership = await getGroupMembership(env, groupId, userId);
      if (!membership) return error("not a member of this group", 403);
      if (membership.role !== "admin") {
        return error("admin role required", 403);
      }

      let body: Json;
      try {
        body = (await request.json()) as Json;
      } catch {
        return error("invalid JSON body", 400);
      }
      if ("send_to_all" in body && typeof body.send_to_all !== "boolean") {
        return error("send_to_all must be a boolean", 400);
      }
      const sendToAll = body.send_to_all === true;
      let title: string, bodyText: string, clientKey: string;
      let originalText: string | null = null;
      let deadline: string | null = null;
      let intendedAudience = "";
      let reminderOffsets: number[] = [];
      try {
        title = requireField(body, "title").trim();
        bodyText = requireField(body, "body").trim();
        clientKey = requireField(body, "client_key").trim();
        if (!title || !bodyText) throw new Error("title and body are required");
        if (clientKey.length > 200) throw new Error("client_key too long");
        if ("original_text" in body && body.original_text != null) {
          originalText = String(body.original_text) || null;
        }
        if ("deadline" in body && body.deadline != null && body.deadline !== undefined) {
          deadline = String(body.deadline).trim() || null;
        }
        if ("intended_audience" in body && body.intended_audience != null) {
          intendedAudience = String(body.intended_audience).trim();
        }
        if (
          "reminder_offsets" in body &&
          body.reminder_offsets !== undefined &&
          body.reminder_offsets !== null
        ) {
          const normalized = normalizeReminderOffsetsInput(body.reminder_offsets);
          if (normalized === null) {
            throw new Error(
              "reminder_offsets must be an array of positive integer minutes",
            );
          }
          reminderOffsets = normalized;
        }
        if (reminderOffsets.length > 0 && !deadline) {
          throw new Error("reminder_offsets require a deadline");
        }
      } catch (e) {
        return error(String(e?.message ?? e), 400);
      }

      // A targeted send must name a configured label. Missing labels are never
      // widened to everyone; "Send to all" must be sent explicitly as true.
      let audienceCanonical: string | null = null;
      if (!sendToAll) {
        const raw = body.audience_label == null ? "" : String(body.audience_label).trim();
        if (!raw) {
          return error("audience_label is required unless send_to_all is true", 400);
        }
        audienceCanonical = await findConfiguredLabel(env, groupId, raw);
        if (!audienceCanonical) {
          return error("audience label is not configured for this group", 400);
        }
      }
      const finalAudience =
        intendedAudience || (sendToAll ? "All group members" : audienceCanonical!);

      // Idempotent retry: the same admin + group + client_key returns the
      // originally stored notice without creating duplicate deliveries.
      const existingNotice = await env.DB.prepare(
        "SELECT id FROM group_notices WHERE sender_id = ? AND group_id = ? AND client_key = ?",
      )
        .bind(userId, groupId, clientKey)
        .first();
      if (existingNotice) {
        const existingId = String((existingNotice as Json).id);
        const notice = await getGroupNoticeWithCount(env, existingId);
        return json(
          {
            notice,
            recipient_count: Number((notice as Json | null)?.recipient_count ?? 0),
            idempotent: true,
          },
          200,
        );
      }

      const { results } = sendToAll
        ? await env.DB.prepare(
            "SELECT user_id FROM group_members WHERE group_id = ?",
          )
            .bind(groupId)
            .all()
        : await env.DB.prepare(
            `SELECT user_id FROM group_members
             WHERE group_id = ? AND audience_label IS NOT NULL
               AND lower(audience_label) = lower(?)`,
          )
            .bind(groupId, audienceCanonical)
            .all();
      const recipients = ((results ?? []) as Json[]).map((r) =>
        String(r.user_id)
      );
      if (!sendToAll && recipients.length === 0) {
        return error("no group members have that audience label", 400);
      }
      if (recipients.length === 0) {
        return error("group has no members", 400);
      }

      const id = crypto.randomUUID();
      const now = new Date().toISOString();
      const statements = [
        env.DB.prepare(
          `INSERT INTO group_notices (
            id, group_id, sender_id, client_key, title, body, original_text,
            intended_audience, audience_label, deadline, reminder_offsets,
            send_to_all, recipient_count, created_at
          ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`,
        ).bind(
          id,
          groupId,
          userId,
          clientKey,
          title,
          bodyText,
          originalText,
          finalAudience,
          sendToAll ? null : audienceCanonical,
          deadline,
          JSON.stringify(reminderOffsets),
          sendToAll ? 1 : 0,
          recipients.length,
          now,
        ),
        ...recipients.map((recipientId) =>
          env.DB.prepare(
            `INSERT OR IGNORE INTO notice_deliveries (
              notice_id, group_id, user_id, audience_label, delivered_at
            ) VALUES (?, ?, ?, ?, ?)`,
          ).bind(
            id,
            groupId,
            recipientId,
            sendToAll ? null : audienceCanonical,
            now,
          )
        ),
      ];
      try {
        await env.DB.batch(statements);
      } catch (e) {
        if (isUniqueConstraintError(e)) {
          const raced = await env.DB.prepare(
            "SELECT id FROM group_notices WHERE sender_id = ? AND group_id = ? AND client_key = ?",
          )
            .bind(userId, groupId, clientKey)
            .first();
          if (raced) {
            const racedId = String((raced as Json).id);
            const notice = await getGroupNoticeWithCount(env, racedId);
            return json(
              {
                notice,
                recipient_count: Number(
                  (notice as Json | null)?.recipient_count ?? 0,
                ),
                idempotent: true,
              },
              200,
            );
          }
        }
        throw e;
      }
      const pushRecipients = recipients.filter(
        (recipientId) => recipientId !== userId,
      );
      if (pushRecipients.length > 0) {
        await persistAndDispatchPushEvents(
          env,
          pushRecipients.map((recipientId) => ({
            id: `notice:${id}:${recipientId}`,
            type: "group_notice" as const,
            userId: recipientId,
            groupId,
            noticeId: id,
          })),
        );
      }
      const notice = await getGroupNoticeWithCount(env, id);
      return json(
        { notice, recipient_count: recipients.length, idempotent: false },
        200,
      );
    }

    /* -------------------------------------------------------------- */
    /*  Delivered group notices (recipient-only inbox sync)          */
    /* -------------------------------------------------------------- */

    if (path === "/group-notices" && method === "GET") {
      let userId: string;
      try {
        userId = await authenticatedUserId(request, env);
      } catch (e) {
        return error("Sign in to continue.", 401);
      }
      const { results } = await env.DB.prepare(
        `SELECT n.*, g.name AS group_name, p.username AS sender_username,
                d.delivered_at, d.audience_label AS delivery_audience_label
         FROM notice_deliveries d
         JOIN group_notices n ON n.id = d.notice_id
         JOIN groups g ON g.id = n.group_id
         LEFT JOIN profiles p ON p.id = n.sender_id
         WHERE d.user_id = ?
         ORDER BY n.created_at DESC`,
      )
        .bind(userId)
        .all();
      const notices = ((results ?? []) as Json[]).map((row) =>
        groupNoticeToJson({
          ...row,
          audience_label: row.send_to_all ? null : (row.audience_label ?? null),
        })
      );
      return json({ notices }, 200);
    }

    const groupNoticeMatch = path.match(/^\/group-notices\/([^\/]+)$/);
    if (groupNoticeMatch && method === "GET") {
      let userId: string;
      try {
        userId = await authenticatedUserId(request, env);
      } catch (e) {
        return error("Sign in to continue.", 401);
      }
      const noticeId = decodePathSegment(groupNoticeMatch[1]);
      if (noticeId === null) return error("not found", 404);
      const row = await env.DB.prepare(
        `SELECT n.*, g.name AS group_name, p.username AS sender_username,
                d.delivered_at
         FROM notice_deliveries d
         JOIN group_notices n ON n.id = d.notice_id
         JOIN groups g ON g.id = n.group_id
         LEFT JOIN profiles p ON p.id = n.sender_id
         WHERE n.id = ? AND d.user_id = ?`,
      )
        .bind(noticeId, userId)
        .first();
      if (!row) return error("not found", 404);
      return json({ notice: groupNoticeToJson(row as Json) }, 200);
    }

    return json({ error: "not found" }, 404);
  },
} satisfies ExportedHandler<Env>;

function profileRowToJson(row: Json): Json {
  const group = resolveProfileGroup(row);
  return {
    id: row.id,
    full_name: row.full_name,
    username: row.username,
    college: row.college,
    course_branch: row.course_branch,
    batch_year: row.batch_year,
    semester: row.semester,
    section: row.section,
    lab_group: group.labGroup,
    group_type: group.type,
    group_value: group.value,
    roll_number: row.roll_number ?? null,
    erp_number: row.erp_number ?? null,
    role: row.role,
    nid: row.nid ?? null,
    created_at: row.created_at,
    updated_at: row.updated_at,
  };
}
