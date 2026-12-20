// Integration tests for NID, groups, targeted delivery, and idempotency.
// Runs the real Worker locally with wrangler dev + local D1 and a local JWKS
// server issuing ES256 Supabase-shaped test tokens. Never touches remote D1.
import http from "node:http";
import { spawn, spawnSync } from "node:child_process";
import { mkdtempSync, readFileSync, readdirSync, statSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { DatabaseSync } from "node:sqlite";
import { generateKeyPair, exportJWK, exportPKCS8, SignJWT } from "jose";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const apiDir = path.resolve(__dirname, "..");
const persistDir = mkdtempSync(path.join(tmpdir(), "noticesync-api-test-"));
const workerPort = 18787;
const jwksPort = 18788;
const base = `http://127.0.0.1:${workerPort}`;
const issuer = `http://127.0.0.1:${jwksPort}/auth/v1`;

let passed = 0;
const failures = [];
function check(condition, label, detail = "") {
  if (condition) {
    passed++;
    console.log(`  ok - ${label}`);
  } else {
    failures.push(label + (detail ? `: ${detail}` : ""));
    console.log(`  FAIL - ${label}${detail ? `: ${detail}` : ""}`);
  }
}

async function req(method, route, token, body) {
  const res = await fetch(base + route, {
    method,
    headers: {
      ...(token ? { Authorization: `Bearer ${token}` } : {}),
      ...(body !== undefined ? { "Content-Type": "application/json" } : {}),
    },
    body: body !== undefined ? JSON.stringify(body) : undefined,
  });
  let data = null;
  const text = await res.text();
  try {
    data = text ? JSON.parse(text) : null;
  } catch {
    data = text;
  }
  return { status: res.status, data };
}

function profileBody(username, extra = {}) {
  return {
    full_name: `User ${username}`,
    username,
    college: "VGU",
    course_branch: "Computer Science",
    batch_year: 2026,
    semester: 5,
    section: "A",
    ...extra,
  };
}

let privateKey;
let jwksServer;
let worker;
const fcmPort = 18789;
let fcmServer;
const fcmRequests = [];
const fcmInvalidTokens = new Set(["bad-token"]);

function findSqliteFile(dir) {
  for (const entry of readdirSync(dir)) {
    const full = path.join(dir, entry);
    if (statSync(full).isDirectory()) {
      const nested = findSqliteFile(full);
      if (nested) return nested;
    } else if (entry.endsWith(".sqlite")) {
      return full;
    }
  }
  return null;
}

async function main() {
  // 1. Local JWKS server.
  const pair = await generateKeyPair("ES256", { extractable: true });
  privateKey = pair.privateKey;
  const jwk = await exportJWK(pair.publicKey);
  jwk.alg = "ES256";
  jwk.use = "sig";
  jwk.kid = "test-key";
  jwksServer = http.createServer((request, response) => {
    if (request.url === "/auth/v1/.well-known/jwks.json") {
      response.writeHead(200, { "Content-Type": "application/json" });
      response.end(JSON.stringify({ keys: [jwk] }));
    } else {
      response.writeHead(404);
      response.end("not found");
    }
  });
  await new Promise((resolve) => jwksServer.listen(jwksPort, "127.0.0.1", resolve));

  // 1b. Local mock FCM OAuth token + messages:send endpoints.
  const rsaPair = await generateKeyPair("RS256", { extractable: true });
  const privatePem = await exportPKCS8(rsaPair.privateKey);
  const serviceAccount = {
    project_id: "noticesync-test",
    client_email: "fcm-test@noticesync-test.iam.gserviceaccount.com",
    private_key: privatePem,
    token_uri: `http://127.0.0.1:${fcmPort}/token`,
  };
  fcmServer = http.createServer((request, response) => {
    let raw = "";
    request.on("data", (chunk) => (raw += chunk));
    request.on("end", () => {
      if (request.url === "/token" && request.method === "POST") {
        response.writeHead(200, { "Content-Type": "application/json" });
        response.end(
          JSON.stringify({ access_token: "test-fcm-access", expires_in: 3600 }),
        );
        return;
      }
      if (request.url === "/send" && request.method === "POST") {
        let parsed = null;
        try {
          parsed = JSON.parse(raw);
        } catch {
          parsed = null;
        }
        const token = parsed?.message?.token;
        if (!token || fcmInvalidTokens.has(token)) {
          response.writeHead(404, { "Content-Type": "application/json" });
          response.end(JSON.stringify({ error: { status: "UNREGISTERED" } }));
          return;
        }
        fcmRequests.push(parsed);
        response.writeHead(200, { "Content-Type": "application/json" });
        response.end(
          JSON.stringify({
            name: `projects/noticesync-test/messages/${fcmRequests.length}`,
          }),
        );
        return;
      }
      response.writeHead(404);
      response.end("not found");
    });
  });
  await new Promise((resolve) => fcmServer.listen(fcmPort, "127.0.0.1", resolve));

  // 2. Apply migrations to a throwaway local D1 database.
  const migrate = spawnSync(
    "npx",
    [
      "wrangler",
      "d1",
      "migrations",
      "apply",
      "noticesync",
      "--local",
      "--persist-to",
      persistDir,
    ],
    { cwd: apiDir, encoding: "utf8" },
  );
  if (migrate.status !== 0) {
    throw new Error(`migration failed: ${migrate.stderr || migrate.stdout}`);
  }
  const sqliteFile = findSqliteFile(persistDir);
  if (!sqliteFile) throw new Error("could not locate local D1 sqlite file");
  const db = new DatabaseSync(sqliteFile);

  // Seed a legacy pre-NID profile to verify lazy NID issuance on GET /me.
  const now = new Date().toISOString();
  db.prepare(
    `INSERT INTO profiles (
      id, full_name, username, college, course_branch, batch_year,
      semester, section, role, created_at, updated_at
    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'student', ?, ?)`,
  ).run(
    "legacy-user",
    "Legacy User",
    "legacy_user",
    "VGU",
    "Computer Science",
    2026,
    5,
    "A",
    now,
    now,
  );

  // Seed legacy profiles with free-text lab_group to verify backward-compatible
  // typed group derivation (simple values) and preservation (combined B/2).
  const insertLegacyGroupProfile = db.prepare(
    `INSERT INTO profiles (
      id, full_name, username, college, course_branch, batch_year,
      semester, section, lab_group, role, created_at, updated_at
    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 'student', ?, ?)`,
  );
  insertLegacyGroupProfile.run(
    "legacy-group-b-user", "Legacy Group B", "legacy_group_b", "VGU",
    "Computer Science", 2026, 5, "A", "Group B", now, now,
  );
  insertLegacyGroupProfile.run(
    "legacy-combined-user", "Legacy Combined", "legacy_combined", "VGU",
    "Computer Science", 2026, 5, "A", "B/2", now, now,
  );
  insertLegacyGroupProfile.run(
    "legacy-number-user", "Legacy Number", "legacy_number", "VGU",
    "Computer Science", 2026, 5, "A", "2", now, now,
  );

  // 3. Start the Worker locally with test auth vars.
  worker = spawn(
    "npx",
    [
      "wrangler",
      "dev",
      "--local",
      "--port",
      String(workerPort),
      "--persist-to",
      persistDir,
      "--var",
      `SUPABASE_URL:http://127.0.0.1:${jwksPort}`,
      "--var",
      `SUPABASE_JWT_ISSUER:${issuer}`,
      "--var",
      `FCM_SERVICE_ACCOUNT_JSON:${JSON.stringify(serviceAccount)}`,
      "--var",
      `FCM_ENDPOINT:http://127.0.0.1:${fcmPort}/send`,
    ],
    { cwd: apiDir, stdio: ["ignore", "pipe", "pipe"] },
  );
  let workerLog = "";
  worker.stdout.on("data", (d) => (workerLog += d.toString()));
  worker.stderr.on("data", (d) => (workerLog += d.toString()));

  const health = await waitForHealth();
  if (!health) {
    throw new Error(`worker did not start:\n${workerLog}`);
  }
  check(health.status === "ok", "Worker /health responds");

  console.log("\nApp update metadata");
  const releaseMetadata = JSON.parse(
    readFileSync(path.join(apiDir, "src", "release-metadata.json"), "utf8"),
  );
  let versionRes = await req("GET", "/app-version", null);
  check(versionRes.status === 200, "GET /app-version is public without auth", `${versionRes.status}`);
  const versionKeys = Object.keys(versionRes.data ?? {}).sort();
  check(
    JSON.stringify(versionKeys) ===
      JSON.stringify(["assetUrl", "latestVersionCode", "releaseNotes", "releaseUrl", "versionName"]),
    "GET /app-version returns exact update metadata keys",
    JSON.stringify(versionKeys),
  );
  check(
    versionRes.data?.latestVersionCode === releaseMetadata.latestVersionCode &&
      versionRes.data?.versionName === releaseMetadata.versionName &&
      JSON.stringify(versionRes.data?.releaseNotes) === JSON.stringify(releaseMetadata.releaseNotes) &&
      versionRes.data?.releaseUrl === releaseMetadata.releaseUrl &&
      versionRes.data?.assetUrl === releaseMetadata.assetUrl,
    "GET /app-version matches explicit release-metadata.json",
    JSON.stringify(versionRes.data),
  );
  check(
    versionRes.data?.latestVersionCode === 9 &&
      versionRes.data?.versionName === "0.5.0-beta.4",
    "Initial update metadata points at publicly released beta 4 (code 9)",
    JSON.stringify(versionRes.data),
  );
  check(
    versionRes.data?.latestVersionCode !== 10 &&
      versionRes.data?.versionName !== "0.5.0-beta.5",
    "Unreleased beta 5 build is excluded from live metadata",
  );
  const releasePrefix = "https://github.com/MonkyeDLuffy/NoticeSync/releases/";
  check(
    typeof versionRes.data?.releaseUrl === "string" &&
      versionRes.data.releaseUrl === `${releasePrefix}tag/v${versionRes.data.versionName}`,
    "releaseUrl points at the official GitHub release for versionName",
    String(versionRes.data?.releaseUrl),
  );
  check(
    typeof versionRes.data?.assetUrl === "string" &&
      versionRes.data.assetUrl ===
        `${releasePrefix}download/v${versionRes.data.versionName}/NoticeSync-${versionRes.data.versionName}.apk`,
    "assetUrl points at the official GitHub APK asset for versionName",
    String(versionRes.data?.assetUrl),
  );
  check(
    Array.isArray(versionRes.data?.releaseNotes) &&
      versionRes.data.releaseNotes.length > 0 &&
      versionRes.data.releaseNotes.every(
        (note) => typeof note === "string" && note.trim().length > 0,
      ),
    "releaseNotes is a non-empty list of What's new items",
    JSON.stringify(versionRes.data?.releaseNotes),
  );
  versionRes = await req("POST", "/app-version", null, {});
  check(versionRes.status === 404, "POST /app-version is not exposed", `${versionRes.status}`);

  const tokenFor = async (sub, claims = {}) => {
    const { __exp, ...rest } = claims;
    return new SignJWT({ role: "authenticated", ...rest })
      .setProtectedHeader({ alg: "ES256", kid: "test-key" })
      .setIssuer(issuer)
      .setAudience("authenticated")
      .setSubject(sub)
      .setIssuedAt()
      .setExpirationTime(__exp ?? "1h")
      .sign(privateKey);
  };

  const adminId = "admin-user";
  const bobId = "bob-user";
  const carolId = "carol-user";
  const daveId = "dave-user";
  const erinId = "erin-user";
  const frankId = "frank-user";
  const adminToken = await tokenFor(adminId);
  const bobToken = await tokenFor(bobId);
  const carolToken = await tokenFor(carolId);
  const daveToken = await tokenFor(daveId);
  const erinToken = await tokenFor(erinId);
  const frankToken = await tokenFor(frankId);
  const legacyToken = await tokenFor("legacy-user");

  console.log("\nNID + profile");
  // Legacy profile gets NID lazily on GET /me.
  let r = await req("GET", "/me", legacyToken);
  check(r.status === 200 && /^NS-[A-Z2-9]{8}$/.test(r.data?.profile?.nid ?? ""), "Existing profile receives NID on GET /me", JSON.stringify(r.data));
  const legacyNid = r.data.profile.nid;
  const registryLegacy = db.prepare("SELECT nid, user_id FROM nid_registry WHERE nid = ?").get(legacyNid);
  check(registryLegacy?.user_id === "legacy-user", "Issued NID is recorded in nid_registry");

  // Create admin/bob/carol/dave profiles.
  r = await req("PUT", "/me", adminToken, profileBody("AdminOne"));
  check(r.status === 200 && /^NS-[A-Z2-9]{8}$/.test(r.data?.profile?.nid ?? ""), "New account receives NID on PUT /me", JSON.stringify(r.data));
  const adminNid = r.data.profile.nid;
  check(r.data.profile.id === adminId, "Supabase sub remains internal account id");

  r = await req("PUT", "/me", bobToken, profileBody("bob"));
  const bobNid = r.data.profile.nid;
  check(r.status === 200 && !!bobNid, "Bob profile created with NID");
  r = await req("PUT", "/me", carolToken, profileBody("Carol"));
  const carolNid = r.data.profile.nid;
  check(r.status === 200 && !!carolNid, "Carol profile created with NID");
  r = await req("PUT", "/me", daveToken, profileBody("Dave"));
  const daveNid = r.data.profile.nid;
  check(r.status === 200 && !!daveNid, "Dave profile created with NID");
  r = await req("PUT", "/me", erinToken, profileBody("Erin"));
  check(r.status === 200 && !!r.data.profile.nid, "Erin profile created with NID");
  r = await req("PUT", "/me", frankToken, profileBody("Frank"));
  check(r.status === 200 && !!r.data.profile.nid, "Frank profile created with NID");
  const allNids = [legacyNid, adminNid, bobNid, carolNid, daveNid];
  check(new Set(allNids).size === allNids.length, "Issued NIDs are unique");

  // Username case-insensitive uniqueness preserved.
  r = await req("PUT", "/me", daveToken, profileBody("BOB"));
  check(r.status === 409, "Case-insensitive duplicate username rejected with 409", `${r.status} ${JSON.stringify(r.data)}`);

  // NID immutable across username changes and ignores client-supplied nid.
  r = await req("PUT", "/me", adminToken, { ...profileBody("AdminRenamed"), nid: "NS-HACKED00" });
  check(r.status === 200 && r.data.profile.nid === adminNid, "NID immutable across username change and client nid ignored", JSON.stringify(r.data));
  check(r.data.profile.username === "AdminRenamed", "Username change succeeds");
  r = await req("PUT", "/me", adminToken, profileBody("bob"));
  check(r.status === 409, "Username conflict on update rejected (409)");
  db.prepare("UPDATE profiles SET nid = NULL WHERE id = ?").run(daveId);
  r = await req("GET", "/me", daveToken);
  const daveNewNid = r.data?.profile?.nid;
  check(r.status === 200 && /^NS-[A-Z2-9]{8}$/.test(daveNewNid ?? "") && daveNewNid !== daveNid, "Profile missing NID is repaired on GET /me", `${daveNewNid}`);
  const registryCount = db.prepare("SELECT COUNT(*) AS c FROM nid_registry").get().c;
  check(registryCount >= 6, "nid_registry retains all issued reservations");

  // Deletion reservation: delete Dave's profile, recreate, NID must differ and old stays reserved.
  db.prepare("DELETE FROM profiles WHERE id = ?").run(daveId);
  r = await req("PUT", "/me", daveToken, profileBody("Dave"));
  const daveSecondNid = r.data?.profile?.nid;
  check(r.status === 200 && daveSecondNid && daveSecondNid !== daveNewNid, "Re-created profile receives a fresh NID after deletion");
  const oldReservation = db.prepare("SELECT nid FROM nid_registry WHERE nid = ?").get(daveNewNid);
  check(!!oldReservation, "Deleted profile's NID stays reserved in nid_registry");
  let duplicateRejected = false;
  try {
    db.prepare("INSERT INTO nid_registry (nid, user_id, issued_at) VALUES (?, ?, ?)").run(daveNewNid, "attacker", now);
  } catch {
    duplicateRejected = true;
  }
  check(duplicateRejected, "D1 enforces nid_registry primary-key uniqueness");

  console.log("\nProfile section + typed academic group");
  const groupProfileToken = await tokenFor("profile-group-user");
  const groupProfileId = "profile-group-user";

  // Save Section B + Group 2 (Number), then reopen.
  r = await req("PUT", "/me", groupProfileToken, profileBody("ProfileGroups", {
    section: "B",
    group_type: "NUMBER",
    group_value: "02",
    lab_group: "ignored legacy",
  }));
  check(
    r.status === 200 &&
      r.data?.profile?.section === "B" &&
      r.data?.profile?.group_type === "NUMBER" &&
      r.data?.profile?.group_value === "2" &&
      r.data?.profile?.lab_group === "Group 2",
    "PUT stores Section B + Number Group 2 with normalized value and canonical mirror",
    JSON.stringify(r.data),
  );
  let groupRow = db.prepare(
    "SELECT section, group_type, group_value, lab_group FROM profiles WHERE id = ?",
  ).get(groupProfileId);
  check(
    groupRow?.section === "B" &&
      groupRow?.group_type === "NUMBER" &&
      groupRow?.group_value === "2" &&
      groupRow?.lab_group === "Group 2",
    "D1 persists typed group columns and mirrored lab_group",
    JSON.stringify(groupRow),
  );
  r = await req("GET", "/me", groupProfileToken);
  check(
    r.status === 200 &&
      r.data?.profile?.section === "B" &&
      r.data?.profile?.group_type === "NUMBER" &&
      r.data?.profile?.group_value === "2" &&
      r.data?.profile?.lab_group === "Group 2",
    "GET /me reopens Section B + Number Group 2",
    JSON.stringify(r.data),
  );

  // Edit to Section A + Group B (Alphabet), then reopen.
  r = await req("PUT", "/me", groupProfileToken, profileBody("ProfileGroups", {
    section: "A",
    group_type: "ALPHABET",
    group_value: "b",
  }));
  check(
    r.status === 200 &&
      r.data?.profile?.section === "A" &&
      r.data?.profile?.group_type === "ALPHABET" &&
      r.data?.profile?.group_value === "B" &&
      r.data?.profile?.lab_group === "Group B",
    "PUT edits to Section A + Alphabet Group B and uppercases value",
    JSON.stringify(r.data),
  );
  r = await req("GET", "/me", groupProfileToken);
  check(
    r.status === 200 &&
      r.data?.profile?.section === "A" &&
      r.data?.profile?.group_type === "ALPHABET" &&
      r.data?.profile?.group_value === "B" &&
      r.data?.profile?.lab_group === "Group B",
    "GET /me reopens edited Section A + Alphabet Group B",
    JSON.stringify(r.data),
  );

  // Section labels are free (not capped at A-D): numeric 5 and custom E
  // round-trip through /me and D1 with independent typed groups.
  r = await req("PUT", "/me", groupProfileToken, profileBody("ProfileGroups", {
    section: "5",
    group_type: "ALPHABET",
    group_value: "B",
  }));
  check(
    r.status === 200 &&
      r.data?.profile?.section === "5" &&
      r.data?.profile?.group_type === "ALPHABET" &&
      r.data?.profile?.group_value === "B" &&
      r.data?.profile?.lab_group === "Group B",
    "PUT stores numeric Section 5 + Alphabet Group B",
    JSON.stringify(r.data),
  );
  r = await req("PUT", "/me", groupProfileToken, profileBody("ProfileGroups", {
    section: "E",
    group_type: "NUMBER",
    group_value: "02",
  }));
  check(
    r.status === 200 &&
      r.data?.profile?.section === "E" &&
      r.data?.profile?.group_type === "NUMBER" &&
      r.data?.profile?.group_value === "2" &&
      r.data?.profile?.lab_group === "Group 2",
    "PUT edits to Section E + Number Group 2",
    JSON.stringify(r.data),
  );
  r = await req("GET", "/me", groupProfileToken);
  check(
    r.status === 200 &&
      r.data?.profile?.section === "E" &&
      r.data?.profile?.group_type === "NUMBER" &&
      r.data?.profile?.group_value === "2" &&
      r.data?.profile?.lab_group === "Group 2",
    "GET /me reopens Section E + Number Group 2",
    JSON.stringify(r.data),
  );

  // Clear group, then confirm typed NONE does not leak the previous value.
  r = await req("PUT", "/me", groupProfileToken, profileBody("ProfileGroups", {
    section: "A",
    group_type: "NONE",
    group_value: null,
    lab_group: null,
  }));
  check(
    r.status === 200 &&
      r.data?.profile?.group_type === "NONE" &&
      r.data?.profile?.group_value === null &&
      r.data?.profile?.lab_group === null,
    "PUT clears typed group to NONE",
    JSON.stringify(r.data),
  );

  // Legacy simple lab_group values derive typed fields on read.
  r = await req("GET", "/me", await tokenFor("legacy-group-b-user"));
  check(
    r.status === 200 &&
      r.data?.profile?.lab_group === "Group B" &&
      r.data?.profile?.group_type === "ALPHABET" &&
      r.data?.profile?.group_value === "B",
    "Legacy 'Group B' profile derives Alphabet B on read",
    JSON.stringify(r.data),
  );
  r = await req("GET", "/me", await tokenFor("legacy-number-user"));
  check(
    r.status === 200 &&
      r.data?.profile?.lab_group === "2" &&
      r.data?.profile?.group_type === "NUMBER" &&
      r.data?.profile?.group_value === "2",
    "Legacy '2' profile derives Number 2 on read",
    JSON.stringify(r.data),
  );
  // Combined legacy B/2 is ambiguous and must remain legacy text.
  r = await req("GET", "/me", await tokenFor("legacy-combined-user"));
  check(
    r.status === 200 &&
      r.data?.profile?.lab_group === "B/2" &&
      r.data?.profile?.group_type === "NONE" &&
      r.data?.profile?.group_value === null,
    "Legacy combined 'B/2' stays unresolved legacy text (never assumed B = 2)",
    JSON.stringify(r.data),
  );

  // Old clients PUT without group_type: simple lab_group derives typed fields.
  const legacyClientToken = await tokenFor("legacy-client-user");
  r = await req("PUT", "/me", legacyClientToken, profileBody("LegacyClient", {
    section: "C",
    lab_group: "Group B",
  }));
  check(
    r.status === 200 &&
      r.data?.profile?.group_type === "ALPHABET" &&
      r.data?.profile?.group_value === "B" &&
      r.data?.profile?.lab_group === "Group B",
    "Old-client PUT with simple lab_group derives typed group",
    JSON.stringify(r.data),
  );
  r = await req("GET", "/me", legacyClientToken);
  check(
    r.status === 200 &&
      r.data?.profile?.group_type === "ALPHABET" &&
      r.data?.profile?.group_value === "B",
    "Derived group persists across GET for old-client profile",
    JSON.stringify(r.data),
  );
  // Old-client PUT with combined B/2 preserves it as legacy text.
  r = await req("PUT", "/me", legacyClientToken, profileBody("LegacyClient", {
    section: "C",
    lab_group: "B/2",
  }));
  check(
    r.status === 200 &&
      r.data?.profile?.group_type === "NONE" &&
      r.data?.profile?.group_value === null &&
      r.data?.profile?.lab_group === "B/2",
    "Old-client PUT with combined lab_group preserves legacy text",
    JSON.stringify(r.data),
  );
  // Typed NONE may preserve unresolved legacy text (Android behavior).
  r = await req("PUT", "/me", legacyClientToken, profileBody("LegacyClient", {
    section: "C",
    group_type: "NONE",
    group_value: null,
    lab_group: "B/2",
  }));
  check(
    r.status === 200 &&
      r.data?.profile?.group_type === "NONE" &&
      r.data?.profile?.group_value === null &&
      r.data?.profile?.lab_group === "B/2",
    "Typed NONE keeps unresolved legacy B/2 text without deriving",
    JSON.stringify(r.data),
  );

  // Validation rejects invalid typed group input with 400.
  const invalidGroupCases = [
    ["invalid group_type", { group_type: "ROMAN", group_value: "B" }],
    ["Number group_type with alphabetic value", { group_type: "NUMBER", group_value: "B" }],
    ["Number zero", { group_type: "NUMBER", group_value: "0" }],
    ["Number too large", { group_type: "NUMBER", group_value: "10000" }],
    ["Alphabet with numeric value", { group_type: "ALPHABET", group_value: "2" }],
    ["Alphabet value too long", { group_type: "ALPHABET", group_value: "ABCDEFGHIJK" }],
    ["Alphabet missing value", { group_type: "ALPHABET", group_value: null }],
    ["NONE with group_value", { group_type: "NONE", group_value: "2" }],
  ];
  for (const [label, extra] of invalidGroupCases) {
    r = await req("PUT", "/me", legacyClientToken, profileBody("LegacyClient", {
      section: "C",
      ...extra,
    }));
    check(r.status === 400, `Invalid group input rejected: ${label}`, `${r.status} ${JSON.stringify(r.data)}`);
  }
  r = await req("GET", "/me", legacyClientToken);
  check(
    r.status === 200 &&
      r.data?.profile?.section === "C" &&
      r.data?.profile?.group_type === "NONE" &&
      r.data?.profile?.group_value === null &&
      r.data?.profile?.lab_group === "B/2",
    "Rejected group updates leave stored profile untouched",
    JSON.stringify(r.data),
  );

  console.log("\nGroups, membership, labels, permissions");
  r = await req("POST", "/groups", adminToken, { name: "CSE 2026" });
  check(r.status === 200 && r.data?.group?.role === "admin", "User creates group and becomes first admin", JSON.stringify(r.data));
  const groupId = r.data.group.id;
  check(r.data.group.members?.length === 1 && r.data.group.members[0].user_id === adminId, "Creator is the first member");

  // Add by @username and by NID.
  r = await req("POST", `/groups/${groupId}/members`, adminToken, { identifier: "@bob" });
  check(r.status === 200 && r.data?.member?.user_id === bobId && r.data.member.role === "member", "Admin adds member by exact @username", JSON.stringify(r.data));
  r = await req("POST", `/groups/${groupId}/members`, adminToken, { identifier: carolNid });
  check(r.status === 200 && r.data?.member?.user_id === carolId && r.data.member.role === "member", "Admin adds member by NID", JSON.stringify(r.data));
  r = await req("POST", `/groups/${groupId}/members`, adminToken, { identifier: "@bob" });
  check(r.status === 409, "Adding an existing member returns 409");
  r = await req("POST", `/groups/${groupId}/members`, adminToken, { identifier: "@nobody" });
  check(r.status === 404, "Unknown @username returns 404");
  r = await req("POST", `/groups/${groupId}/members`, adminToken, { identifier: "NS-NOTREAL2" });
  check(r.status === 404, "Unknown NID returns 404");

  // Configure labels + aliases.
  r = await req("PUT", `/groups/${groupId}/labels`, adminToken, { label: "Group B/2", aliases: ["B/2", "B2"] });
  check(r.status === 200 && r.data.labels.some((l) => l.label === "Group B/2" && l.aliases.includes("B/2")), "Admin configures audience label with aliases", JSON.stringify(r.data));
  r = await req("PUT", `/groups/${groupId}/labels`, adminToken, { label: "Group A", aliases: ["A"] });
  check(r.status === 200 && r.data.labels.length === 2, "Admin adds second audience label");
  r = await req("PUT", `/groups/${groupId}/labels`, adminToken, { label: "group b/2", aliases: [] });
  check(r.status === 409, "Duplicate label (case-insensitive) rejected");
  r = await req("PUT", `/groups/${groupId}/labels`, adminToken, { label: "Group B/22", aliases: ["B22"], previous_label: "group b/2" });
  check(r.status === 200 && r.data.labels.some((l) => l.label === "Group B/22"), "Admin renames label", JSON.stringify(r.data));
  r = await req("PUT", `/groups/${groupId}/labels`, adminToken, { label: "Group B/2", aliases: ["B/2", "B2"], previous_label: "Group B/22" });
  check(r.status === 200 && r.data.labels.some((l) => l.label === "Group B/2"), "Label restored to Group B/2");
  r = await req("PUT", `/groups/${groupId}/labels`, adminToken, { label: "Group B", aliases: ["B"] });
  check(r.status === 200, "Admin adds overlapping label Group B");

  // Assign labels to members.
  r = await req("PUT", `/groups/${groupId}/members/${bobId}`, adminToken, { audience_label: "group b/2" });
  check(r.status === 200 && r.data.member.audience_label === "Group B/2", "Admin assigns configured label to matching member", JSON.stringify(r.data));
  r = await req("PUT", `/groups/${groupId}/members/${carolId}`, adminToken, { audience_label: "Group A" });
  check(r.status === 200 && r.data.member.audience_label === "Group A", "Admin assigns label to nonmatching member");
  r = await req("PUT", `/groups/${groupId}/members/${carolId}`, adminToken, { audience_label: "Nonexistent" });
  check(r.status === 400, "Unknown audience label rejected");

  // Non-admin / non-member permissions.
  r = await req("POST", `/groups/${groupId}/members`, bobToken, { identifier: "@dave" });
  check(r.status === 403, "Non-admin member rejected adding members (403)", `${r.status}`);
  r = await req("PUT", `/groups/${groupId}/labels`, bobToken, { label: "X", aliases: [] });
  check(r.status === 403, "Non-admin member rejected editing labels (403)");
  r = await req("PUT", `/groups/${groupId}/members/${carolId}`, bobToken, { role: "admin" });
  check(r.status === 403, "Non-admin member rejected promoting members (403)");
  r = await req("POST", `/groups/${groupId}/notices`, bobToken, { client_key: "bad-1", title: "T", body: "B", audience_label: "Group A" });
  check(r.status === 403, "Non-admin member rejected sending notices (403)", `${r.status}`);
  r = await req("GET", `/groups/${groupId}`, daveToken);
  check(r.status === 403, "Non-member rejected reading group detail (403)");
  r = await req("GET", "/groups", daveToken);
  check(r.status === 200 && r.data.groups.length === 0, "Non-member sees no joined groups");

  // Joined group list + role.
  r = await req("GET", "/groups", bobToken);
  check(r.status === 200 && r.data.groups.length === 1 && r.data.groups[0].role === "member" && r.data.groups[0].member_count === 3, "Member sees joined group + role + count", JSON.stringify(r.data));

  // Promote existing member to admin.
  r = await req("PUT", `/groups/${groupId}/members/${bobId}`, adminToken, { role: "admin" });
  check(r.status === 200 && r.data.member.role === "admin", "Admin promotes existing member to admin", JSON.stringify(r.data));
  r = await req("GET", "/groups", bobToken);
  check(r.data.groups[0].role === "admin", "Promoted member now has admin role in group list");
  r = await req("PUT", `/groups/${groupId}/members/${carolId}`, carolToken, { role: "admin" });
  check(r.status === 403, "Plain member Carol still rejected promoting (403)");

  console.log("\nTargeted send, Send to all, idempotency, recipient-only delivery");
  r = await req("POST", `/groups/${groupId}/notices`, adminToken, {
    client_key: "send-target-1",
    title: "Practical exam",
    body: "Practical exam for Group B/2 is on 26 Dec.",
    original_text: "Practical exam for Group B/2 is on 26 Dec.",
    intended_audience: "Group B/2",
    audience_label: "Group B/2",
    deadline: "2026-12-26T10:00:00.000Z",
    send_to_all: false,
  });
  check(r.status === 200 && r.data.recipient_count === 1 && r.data.idempotent === false, "Targeted send resolves recipients on Worker from trusted memberships", JSON.stringify(r.data));
  const targetNoticeId = r.data.notice.id;
  check(r.data.notice.audience_label === "Group B/2" && r.data.notice.group_name === "CSE 2026", "Targeted notice stores canonical label + group name");

  // Replay exact send -> idempotent, no duplicate deliveries.
  r = await req("POST", `/groups/${groupId}/notices`, adminToken, {
    client_key: "send-target-1",
    title: "Practical exam",
    body: "Practical exam for Group B/2 is on 26 Dec.",
    original_text: "Practical exam for Group B/2 is on 26 Dec.",
    intended_audience: "Group B/2",
    audience_label: "Group B/2",
    deadline: "2026-12-26T10:00:00.000Z",
    send_to_all: false,
  });
  check(r.status === 200 && r.data.idempotent === true && r.data.notice.id === targetNoticeId && r.data.recipient_count === 1, "Send replay is idempotent (same notice id, 1 recipient)", JSON.stringify(r.data));
  let deliveryCount = db.prepare("SELECT COUNT(*) AS c FROM notice_deliveries WHERE notice_id = ?").get(targetNoticeId).c;
  check(deliveryCount === 1, "Replay creates no duplicate delivery rows");
  let noticeCount = db.prepare("SELECT COUNT(*) AS c FROM group_notices WHERE group_id = ? AND client_key = ?").get(groupId, "send-target-1").c;
  check(noticeCount === 1, "Replay creates no duplicate group notice rows");

  // Matching member sees it; nonmatching member/admin cannot fetch it.
  r = await req("GET", "/group-notices", bobToken);
  check(r.status === 200 && r.data.notices.some((n) => n.id === targetNoticeId && n.group_name === "CSE 2026"), "Matching member receives targeted notice in inbox feed");
  r = await req("GET", `/group-notices/${targetNoticeId}`, bobToken);
  check(r.status === 200 && r.data.notice.id === targetNoticeId, "Matching member can fetch targeted notice by id");
  r = await req("GET", "/group-notices", carolToken);
  check(r.status === 200 && !r.data.notices.some((n) => n.id === targetNoticeId), "Nonmatching member does not see targeted notice");
  r = await req("GET", `/group-notices/${targetNoticeId}`, carolToken);
  check(r.status === 404, "Nonmatching member cannot fetch targeted notice (404)");
  r = await req("GET", `/group-notices/${targetNoticeId}`, adminToken);
  check(r.status === 404, "Unlabeled admin sender is not auto-delivered targeted notice (404)");
  r = await req("GET", `/group-notices/${targetNoticeId}`, daveToken);
  check(r.status === 404, "Non-member cannot fetch targeted notice (404)");

  // Validation: never widen automatically.
  r = await req("POST", `/groups/${groupId}/notices`, adminToken, {
    client_key: "missing-label",
    title: "No label",
    body: "Body",
    send_to_all: false,
  });
  check(r.status === 400, "Targeted send without audience_label rejected (never widened)");
  r = await req("POST", `/groups/${groupId}/notices`, adminToken, {
    client_key: "bad-label",
    title: "Bad label",
    body: "Body",
    audience_label: "Group Z",
    send_to_all: false,
  });
  check(r.status === 400, "Targeted send with unconfigured label rejected");
  r = await req("PUT", `/groups/${groupId}/labels`, adminToken, { label: "Group Empty", aliases: [] });
  r = await req("POST", `/groups/${groupId}/notices`, adminToken, {
    client_key: "empty-label",
    title: "Empty",
    body: "Body",
    audience_label: "Group Empty",
    send_to_all: false,
  });
  check(r.status === 400, "Targeted send with zero eligible recipients rejected");
  r = await req("POST", `/groups/${groupId}/notices`, adminToken, {
    client_key: "bad-send-all-type",
    title: "Bad",
    body: "Body",
    send_to_all: "true",
  });
  check(r.status === 400, "send_to_all must be an explicit boolean");

  // Send to all.
  r = await req("POST", `/groups/${groupId}/notices`, adminToken, {
    client_key: "send-all-1",
    title: "Holiday",
    body: "College closed tomorrow.",
    intended_audience: "All group members",
    deadline: null,
    send_to_all: true,
  });
  check(r.status === 200 && r.data.recipient_count === 3 && r.data.notice.send_to_all === true, "Send to all delivers to every member of the group", JSON.stringify(r.data));
  const allNoticeId = r.data.notice.id;
  for (const [name, token] of [["admin", adminToken], ["bob", bobToken], ["carol", carolToken]]) {
    r = await req("GET", `/group-notices/${allNoticeId}`, token);
    check(r.status === 200 && r.data.notice.id === allNoticeId && r.data.notice.group_name === "CSE 2026", `${name} receives Send-to-all notice`);
  }
  r = await req("GET", `/group-notices/${allNoticeId}`, daveToken);
  check(r.status === 404, "Non-member cannot fetch Send-to-all notice");
  r = await req("POST", `/groups/${groupId}/notices`, adminToken, {
    client_key: "send-all-1",
    title: "Holiday",
    body: "College closed tomorrow.",
    intended_audience: "All group members",
    send_to_all: true,
  });
  check(r.status === 200 && r.data.idempotent === true && r.data.notice.id === allNoticeId && r.data.recipient_count === 3, "Send-to-all retry is idempotent");
  deliveryCount = db.prepare("SELECT COUNT(*) AS c FROM notice_deliveries WHERE notice_id = ?").get(allNoticeId).c;
  check(deliveryCount === 3, "Send-to-all replay creates no extra deliveries");

  // Targeted send to Group A (Carol) works and doesn't reach Bob.
  r = await req("POST", `/groups/${groupId}/notices`, adminToken, {
    client_key: "send-target-2",
    title: "Group A lab",
    body: "Lab for Group A at 2 pm.",
    audience_label: "Group A",
    send_to_all: false,
  });
  check(r.status === 200 && r.data.recipient_count === 1, "Second targeted send resolves new label");
  const groupANoticeId = r.data.notice.id;
  r = await req("GET", `/group-notices/${groupANoticeId}`, carolToken);
  check(r.status === 200, "Carol receives Group A notice");
  r = await req("GET", `/group-notices/${groupANoticeId}`, bobToken);
  check(r.status === 404, "Bob cannot fetch Group A notice");

  // Existing /notices route remains isolated from group notices.
  r = await req("GET", "/notices", bobToken);
  check(r.status === 200 && Array.isArray(r.data.notices) && r.data.notices.length === 0, "Legacy /notices feed unaffected by group notices");

  // Promote then check group detail shows both admins and label fields.
  r = await req("GET", `/groups/${groupId}`, bobToken);
  const members = r.data.group.members;
  check(members.find((m) => m.user_id === bobId)?.role === "admin" && members.find((m) => m.user_id === bobId)?.audience_label === "Group B/2", "Group detail exposes roles + assigned labels to members");
  check(members.find((m) => m.user_id === adminId)?.nid === adminNid, "Group detail includes public NIDs");

  // Deleting a label clears assignments; label-holder no longer targeted.
  r = await req("DELETE", `/groups/${groupId}/labels?label=${encodeURIComponent("Group A")}`, adminToken);
  check(r.status === 200 && !r.data.labels.some((l) => l.label === "Group A"), "Admin deletes audience label");
  r = await req("GET", `/groups/${groupId}`, adminToken);
  check(r.data.group.members.find((m) => m.user_id === carolId)?.audience_label === null, "Deleting label clears member assignment");

  // Bob (now admin) can send; confirms promotion grants permissions.
  r = await req("POST", `/groups/${groupId}/notices`, bobToken, {
    client_key: "bob-send-1",
    title: "From Bob",
    body: "Bob is admin now.",
    audience_label: "Group B/2",
    send_to_all: false,
  });
  check(r.status === 200 && r.data.recipient_count === 1, "Promoted admin can target their labeled audience", JSON.stringify(r.data));

  console.log("\nAdmin sent history");
  r = await req("GET", `/groups/${groupId}/history`, adminToken);
  const adminHistory = r.data?.notices ?? [];
  check(r.status === 200 && adminHistory.length === 3, "Admin history lists prior sends by this admin", JSON.stringify(r.data));
  const historyTitles = adminHistory.map((n) => n.title);
  check(
    ["Practical exam", "Holiday", "Group A lab"].every((t) => historyTitles.includes(t)),
    "Admin history includes prior targeted and Send-to-all notices",
  );
  check(
    adminHistory.every((n, i) => i === 0 || String(adminHistory[i - 1].created_at) >= String(n.created_at)),
    "Admin history is ordered newest first",
  );
  const histExam = adminHistory.find((n) => n.id === targetNoticeId);
  const histAll = adminHistory.find((n) => n.id === allNoticeId);
  check(histExam?.recipient_count === 1 && histAll?.recipient_count === 3, "History shows recipient counts recorded at send time", JSON.stringify({ exam: histExam?.recipient_count, all: histAll?.recipient_count }));
  check(histAll?.send_to_all === true && histAll?.audience_label === null, "Send-to-all history is labeled accurately (no stale label)");
  check(histExam?.send_to_all === false && histExam?.audience_label === "Group B/2", "Targeted history keeps its audience label");
  check(histExam?.body === undefined, "History list omits full body until detail is requested");

  r = await req("GET", `/groups/${groupId}/history`, bobToken);
  check(
    r.status === 200 &&
      r.data.notices.length === 1 &&
      r.data.notices[0].title === "From Bob",
    "Second admin sees only their own sends in the same group",
    JSON.stringify(r.data),
  );
  r = await req("GET", `/groups/${groupId}/history`, carolToken);
  check(r.status === 403, "Plain member cannot access admin history (403)");
  r = await req("GET", `/groups/${groupId}/history`, daveToken);
  check(r.status === 403, "Non-member cannot access admin history (403)");
  r = await req("GET", `/groups/${groupId}/history`, null);
  check(r.status === 401, "Admin history requires authentication (401)");

  r = await req("GET", `/groups/${groupId}/history/${targetNoticeId}`, adminToken);
  check(
    r.status === 200 &&
      r.data.notice.id === targetNoticeId &&
      r.data.notice.body.includes("Practical exam") &&
      r.data.notice.recipient_count === 1,
    "Admin can open sent-notice detail with full body",
    JSON.stringify(r.data),
  );
  r = await req("GET", `/groups/${groupId}/history/${targetNoticeId}`, bobToken);
  check(r.status === 404, "Another admin cannot read a colleague's sent-notice detail (404)");
  r = await req("GET", `/groups/${groupId}/history/${targetNoticeId}`, carolToken);
  check(r.status === 403, "Member cannot open sent-notice detail (403)");

  r = await req("POST", "/groups", bobToken, { name: "Second Group" });
  const secondGroupId = r.data?.group?.id;
  check(r.status === 200 && !!secondGroupId, "Second admin creates a separate group");
  r = await req("POST", `/groups/${secondGroupId}/notices`, bobToken, {
    client_key: "bob-second-group-1",
    title: "Second group only",
    body: "Only for the second group.",
    send_to_all: true,
  });
  check(r.status === 200 && r.data.recipient_count === 1, "Second group send resolves its own members");
  r = await req("GET", `/groups/${groupId}/history`, adminToken);
  check(r.data.notices.length === 3 && !r.data.notices.some((n) => n.title === "Second group only"), "First group history is isolated from the second group");
  r = await req("GET", `/groups/${secondGroupId}/history`, bobToken);
  check(r.status === 200 && r.data.notices.length === 1 && r.data.notices[0].title === "Second group only", "Second group has its own admin history");
  r = await req("GET", `/groups/${secondGroupId}/history`, adminToken);
  check(r.status === 403, "Admin of another group cannot read this group's history");

  console.log("\nGroup QR invites");
  r = await req("GET", "/.well-known/assetlinks.json", null);
  check(
    r.status === 200 &&
      Array.isArray(r.data) &&
      r.data[0]?.target?.package_name === "app.noticesync" &&
      r.data[0]?.target?.sha256_cert_fingerprints?.some((fp) =>
        /^([0-9A-F]{2}:){31}[0-9A-F]{2}$/.test(fp),
      ),
    "App Links assetlinks.json serves the production package and signing fingerprint",
    JSON.stringify(r.data),
  );
  r = await req("GET", "/join", null);
  check(
    r.status === 200 &&
      typeof r.data === "string" &&
      r.data.includes("noticesync://join") === false &&
      r.data.includes("package=app.noticesync"),
    "Invite landing page explains the app handoff",
  );

  r = await req("POST", `/groups/${groupId}/invite`, null);
  check(r.status === 401, "Admin invite fetch requires authentication (401)");
  r = await req("POST", `/groups/${groupId}/invite/regenerate`, null);
  check(r.status === 401, "Admin invite rotation requires authentication (401)");
  r = await req("POST", `/groups/${groupId}/invite`, carolToken);
  check(r.status === 403, "Plain member cannot fetch the group invite (403)", `${r.status}`);
  r = await req("POST", `/groups/${groupId}/invite/regenerate`, carolToken);
  check(r.status === 403, "Plain member cannot rotate the group invite (403)", `${r.status}`);
  r = await req("POST", `/groups/${groupId}/invite`, daveToken);
  check(r.status === 403, "Non-member cannot fetch the group invite (403)", `${r.status}`);
  r = await req("POST", `/groups/${groupId}/invite/regenerate`, daveToken);
  check(r.status === 403, "Non-member cannot rotate the group invite (403)", `${r.status}`);

  r = await req("POST", `/groups/${groupId}/invite`, adminToken);
  const invite1 = r.data?.code;
  check(
    r.status === 200 && typeof invite1 === "string" && /^[a-f0-9]{32}$/.test(invite1),
    "Admin generates a 128-bit hex invite on demand",
    JSON.stringify(r.data),
  );
  r = await req("POST", `/groups/${groupId}/invite`, adminToken);
  check(r.status === 200 && r.data?.code === invite1, "Reopening invite returns the same active code");
  const storedInvite = db.prepare("SELECT code FROM group_invites WHERE group_id = ?").get(groupId);
  check(storedInvite?.code === invite1, "D1 stores exactly one active invite for the group");
  check(db.prepare("SELECT COUNT(*) AS c FROM group_invites WHERE group_id = ?").get(groupId).c === 1, "Only one invite row exists per group");

  r = await req("POST", "/invites/preview", null, { code: invite1 });
  check(r.status === 401, "Invite preview requires authentication (401)");
  r = await req("POST", "/invites/preview", daveToken, { code: "not-a-code" });
  check(r.status === 400, "Malformed invite code is rejected (400)");
  r = await req("POST", "/invites/preview", daveToken, { code: "0".repeat(32) });
  check(r.status === 410, "Unknown invite code is rejected as no longer valid (410)");
  r = await req("POST", "/invites/preview", daveToken, { code: invite1 });
  check(
    r.status === 200 &&
      r.data?.id === groupId &&
      r.data?.name === "CSE 2026" &&
      r.data?.member === false &&
      r.data?.already_member === false,
    "Invite preview resolves the group name for a non-member",
    JSON.stringify(r.data),
  );
  r = await req("POST", "/invites/join", null, { code: invite1 });
  check(r.status === 401, "Invite join requires authentication (401)");
  r = await req("POST", "/invites/join", daveToken, { code: "f".repeat(32) });
  check(r.status === 410, "Unknown invite code cannot be joined (410)");

  // A preview taken before rotation must not authorize a join after rotation.
  r = await req("POST", "/invites/preview", erinToken, { code: invite1 });
  check(r.status === 200 && r.data?.member === false, "Erin previews the invite before rotation");
  const membersBeforeJoin = db.prepare("SELECT COUNT(*) AS c FROM group_members WHERE group_id = ?").get(groupId).c;
  r = await req("POST", `/groups/${groupId}/invite/regenerate`, adminToken);
  const invite2 = r.data?.code;
  check(
    r.status === 200 && typeof invite2 === "string" && /^[a-f0-9]{32}$/.test(invite2) && invite2 !== invite1,
    "Admin rotation replaces the invite code",
    JSON.stringify(r.data),
  );
  r = await req("POST", "/invites/preview", erinToken, { code: invite1 });
  check(r.status === 410, "Old invite preview fails after rotation (410)");
  r = await req("POST", "/invites/join", erinToken, { code: invite1 });
  check(r.status === 410, "Join with old code fails even after earlier preview (410)", `${r.status}`);
  check(
    !db.prepare("SELECT 1 AS present FROM group_members WHERE group_id = ? AND user_id = ?").get(groupId, erinId),
    "Stale invite join does not create a membership",
  );
  check(
    db.prepare("SELECT COUNT(*) AS c FROM group_members WHERE group_id = ?").get(groupId).c === membersBeforeJoin,
    "Rotation does not remove or duplicate existing memberships",
  );
  check(
    db.prepare("SELECT code FROM group_invites WHERE group_id = ?").get(groupId)?.code === invite2,
    "Rotation overwrites the single active invite row",
  );

  // New invite works for a new member and joins as a regular member.
  r = await req("POST", "/invites/preview", frankToken, { code: invite2 });
  check(
    r.status === 200 && r.data?.name === "CSE 2026" && r.data?.already_member === false,
    "New invite preview works after rotation",
    JSON.stringify(r.data),
  );
  r = await req("POST", "/invites/join", frankToken, { code: invite2 });
  check(
    r.status === 200 && r.data?.member === true && r.data?.already_member === false && r.data?.name === "CSE 2026",
    "New invite joins a student as a regular member",
    JSON.stringify(r.data),
  );
  const frankRow = db.prepare(
    "SELECT role, audience_label FROM group_members WHERE group_id = ? AND user_id = ?",
  ).get(groupId, frankId);
  check(
    frankRow?.role === "member" && frankRow?.audience_label === null,
    "QR join grants only regular membership and no audience label",
    JSON.stringify(frankRow),
  );
  r = await req("POST", "/invites/join", frankToken, { code: invite2 });
  check(
    r.status === 200 && r.data?.member === true && r.data?.already_member === true,
    "Repeat invite join is idempotent and reports already joined",
    JSON.stringify(r.data),
  );
  check(
    db.prepare("SELECT COUNT(*) AS c FROM group_members WHERE group_id = ? AND user_id = ?").get(groupId, frankId).c === 1,
    "Repeat join creates no duplicate membership",
  );
  check(
    db.prepare("SELECT COUNT(*) AS c FROM push_events WHERE id = ?").get(`group-added:${groupId}:${frankId}`).c === 0,
    "Self-join via QR does not emit an Added-to-group push event",
  );
  r = await req("GET", "/groups", frankToken);
  check(
    r.status === 200 &&
      r.data.groups.length === 1 &&
      r.data.groups[0].id === groupId &&
      r.data.groups[0].role === "member",
    "QR-joined member sees the group with member role",
    JSON.stringify(r.data),
  );
  r = await req("GET", `/groups/${groupId}/history`, frankToken);
  check(r.status === 403, "QR-joined member cannot access admin history (403)");
  r = await req("POST", `/groups/${groupId}/invite/regenerate`, frankToken);
  check(r.status === 403, "QR-joined member cannot rotate the invite (403)");

  // Existing admin membership/label survives an idempotent join.
  r = await req("POST", "/invites/join", bobToken, { code: invite2 });
  check(
    r.status === 200 && r.data?.already_member === true,
    "Existing admin joining by QR is idempotent",
    JSON.stringify(r.data),
  );
  r = await req("GET", `/groups/${groupId}`, adminToken);
  const bobAfterJoin = r.data?.group?.members?.find((m) => m.user_id === bobId);
  check(
    bobAfterJoin?.role === "admin" && bobAfterJoin?.audience_label === "Group B/2",
    "QR join does not demote or relabel existing members",
    JSON.stringify(bobAfterJoin),
  );
  r = await req("GET", `/groups/${groupId}`, carolToken);
  check(r.status === 200 && r.data?.group?.role === "member", "Existing member still has access after rotation");

  console.log("\nDevice tokens and FCM push");
  r = await req("POST", "/device-tokens", null, { token: "bob-token" });
  check(r.status === 401, "Device token registration requires authentication");
  r = await req("POST", "/device-tokens", bobToken, { token: "bob-token", platform: "android" });
  check(r.status === 200 && r.data?.ok === true, "Authenticated device token registration succeeds");
  let tokenRow = db.prepare("SELECT user_id FROM device_tokens WHERE token = ?").get("bob-token");
  check(tokenRow?.user_id === bobId, "Registered token is stored for the signed-in account");
  r = await req("POST", "/device-tokens", adminToken, { token: "bob-token" });
  tokenRow = db.prepare("SELECT user_id FROM device_tokens WHERE token = ?").get("bob-token");
  check(r.status === 200 && tokenRow?.user_id === adminId, "Registering the same token reassigns it on account switch");
  r = await req("POST", "/device-tokens", bobToken, { token: "bob-token" });
  tokenRow = db.prepare("SELECT user_id FROM device_tokens WHERE token = ?").get("bob-token");
  check(r.status === 200 && tokenRow?.user_id === bobId, "Token can be reassigned back to the original account");

  await req("POST", "/device-tokens", carolToken, { token: "carol-token" });
  await req("POST", "/device-tokens", daveToken, { token: "bad-token" });
  await req("POST", "/device-tokens", legacyToken, { token: "legacy-token" });

  // Membership addition emits one group_added event; invalid token is removed.
  r = await req("POST", `/groups/${groupId}/members`, adminToken, { identifier: "@Dave" });
  check(r.status === 200, "Dave is newly added to the first group", JSON.stringify(r.data));
  let eventRow = db.prepare("SELECT * FROM push_events WHERE id = ?").get(`group-added:${groupId}:${daveId}`);
  check(eventRow?.type === "group_added" && eventRow?.status === "failed", "Membership push event is persisted and failed invalid-token send recorded", JSON.stringify(eventRow));
  check(!db.prepare("SELECT 1 AS present FROM device_tokens WHERE token = ?").get("bad-token"), "Invalid FCM token is deleted after UNREGISTERED response");
  check(fcmRequests.length === 0, "No push request is counted for an invalid token");

  r = await req("POST", `/groups/${groupId}/members`, adminToken, { identifier: "@legacy_user" });
  check(r.status === 200, "Legacy user is newly added to the first group");
  const addedPush = fcmRequests[fcmRequests.length - 1];
  check(
    addedPush?.message?.token === "legacy-token" &&
      addedPush?.message?.data?.type === "group_added" &&
      addedPush?.message?.data?.group_id === groupId &&
      typeof addedPush?.message?.data?.event_id === "string",
    "New membership sends group_added push with stable event id and group id",
    JSON.stringify(addedPush),
  );
  check(
    JSON.stringify(Object.keys(addedPush?.message?.data ?? {}).sort()) ===
      JSON.stringify(["event_id", "group_id", "type"]),
    "group_added push payload carries identifiers only (no group name/title/body)",
    JSON.stringify(addedPush?.message?.data),
  );
  eventRow = db.prepare("SELECT * FROM push_events WHERE id = ?").get(`group-added:${groupId}:legacy-user`);
  check(eventRow?.status === "sent" && !!eventRow?.sent_at, "Successfully dispatched membership event is marked sent");
  const pushCountAfterAdd = fcmRequests.length;
  r = await req("POST", `/groups/${groupId}/members`, adminToken, { identifier: "@legacy_user" });
  check(r.status === 409 && fcmRequests.length === pushCountAfterAdd, "Re-adding an existing member does not emit another push event");

  // New group notice pushes only Worker-resolved recipients (not the sender).
  await req("POST", "/device-tokens", daveToken, { token: "dave-token" });
  const beforeNoticePush = fcmRequests.length;
  const pushNoticeReq = {
    client_key: "push-notice-1",
    title: "Secret exam title",
    body: "Sensitive body text",
    audience_label: "Group B/2",
    send_to_all: false,
  };
  r = await req("POST", `/groups/${groupId}/notices`, adminToken, pushNoticeReq);
  const pushNoticeId = r.data?.notice?.id;
  check(r.status === 200 && r.data.recipient_count === 1, "Push test targeted notice resolves one recipient");
  check(fcmRequests.length === beforeNoticePush + 1, "Targeted notice sends exactly one push to its resolved recipient");
  const noticePush = fcmRequests[fcmRequests.length - 1];
  check(
    noticePush?.message?.token === "bob-token" &&
      noticePush?.message?.data?.type === "group_notice" &&
      noticePush?.message?.data?.notice_id === pushNoticeId &&
      typeof noticePush?.message?.data?.event_id === "string",
    "Notice push carries event id, type, group id, and notice id",
    JSON.stringify(noticePush),
  );
  const noticePayloadText = JSON.stringify(noticePush);
  check(
    !noticePayloadText.includes("Secret exam title") &&
      !noticePayloadText.includes("Sensitive body text"),
    "Notice title/body text is not included in the push payload",
  );
  check(
    JSON.stringify(Object.keys(noticePush?.message?.data ?? {}).sort()) ===
      JSON.stringify(["event_id", "group_id", "notice_id", "type"]) &&
      !noticePayloadText.includes("CSE 2026") &&
      !("group_name" in (noticePush?.message?.data ?? {})) &&
      !("title" in (noticePush?.message?.data ?? {})) &&
      !("body" in (noticePush?.message?.data ?? {})),
    "Notice push payload carries identifiers only (no group name/title/body)",
    JSON.stringify(noticePush?.message?.data),
  );
  check(!("notification" in (noticePush?.message ?? {})), "Notice push is data-only (client fetches details via API)");
  eventRow = db.prepare("SELECT * FROM push_events WHERE id = ?").get(`notice:${pushNoticeId}:${bobId}`);
  check(eventRow?.status === "sent" && eventRow?.notice_id === pushNoticeId, "Notice push event is persisted and marked sent");
  const pushNoticeEvents = db.prepare("SELECT COUNT(*) AS c FROM push_events WHERE notice_id = ?").get(pushNoticeId).c;

  // Send replay must not duplicate push events or FCM sends.
  const requestsBeforeReplay = fcmRequests.length;
  r = await req("POST", `/groups/${groupId}/notices`, adminToken, pushNoticeReq);
  check(
    r.status === 200 &&
      r.data.idempotent === true &&
      r.data.recipient_count === 1 &&
      fcmRequests.length === requestsBeforeReplay &&
      db.prepare("SELECT COUNT(*) AS c FROM push_events WHERE notice_id = ?").get(pushNoticeId).c === pushNoticeEvents,
    "Notice send replay creates no duplicate push events or FCM sends",
  );

  // Send-to-all excludes the sender from push but keeps all delivery rows.
  const beforeSendAllPush = fcmRequests.length;
  r = await req("POST", `/groups/${groupId}/notices`, adminToken, {
    client_key: "push-send-all-1",
    title: "All hands",
    body: "Whole group notice.",
    send_to_all: true,
  });
  const pushAllId = r.data?.notice?.id;
  const allEventCount = db.prepare("SELECT COUNT(*) AS c FROM push_events WHERE notice_id = ?").get(pushAllId).c;
  check(
    r.status === 200 &&
      r.data.recipient_count === 6 &&
      allEventCount === 5 &&
      fcmRequests.length === beforeSendAllPush + 4,
    "Send-to-all pushes resolved recipients except the sender",
    JSON.stringify({ recipient_count: r.data?.recipient_count, allEventCount, delta: fcmRequests.length - beforeSendAllPush }),
  );

  // Unregister authorization and no-token event status.
  r = await req("DELETE", "/device-tokens?token=bob-token", adminToken);
  check(r.status === 200 && r.data.removed === false, "Another account cannot unregister Bob's device token");
  r = await req("DELETE", "/device-tokens?token=bob-token", bobToken);
  check(r.status === 200 && r.data.removed === true, "Signed-in account can unregister its own device token");
  const beforeNoTokenSend = fcmRequests.length;
  r = await req("POST", `/groups/${groupId}/notices`, adminToken, {
    client_key: "push-notice-nobob",
    title: "No device",
    body: "Bob has no token.",
    audience_label: "Group B/2",
    send_to_all: false,
  });
  const noTokenNoticeId = r.data?.notice?.id;
  eventRow = db.prepare("SELECT * FROM push_events WHERE id = ?").get(`notice:${noTokenNoticeId}:${bobId}`);
  check(
    r.status === 200 &&
      eventRow?.status === "no_token" &&
      fcmRequests.length === beforeNoTokenSend,
    "Event is still persisted with no_token when the recipient has no registered device",
  );

  console.log("\nAdmin reminder offsets");
  // Older notices without reminder offsets keep returning an empty list.
  r = await req("GET", `/group-notices/${allNoticeId}`, adminToken);
  check(
    r.status === 200 &&
      Array.isArray(r.data?.notice?.reminder_offsets) &&
      r.data.notice.reminder_offsets.length === 0,
    "Older notice without admin reminders returns empty reminder_offsets",
    JSON.stringify(r.data?.notice?.reminder_offsets),
  );
  r = await req("GET", `/groups/${groupId}/history/${allNoticeId}`, adminToken);
  check(
    r.status === 200 &&
      Array.isArray(r.data?.notice?.reminder_offsets) &&
      r.data.notice.reminder_offsets.length === 0,
    "Admin history for an older notice returns empty reminder_offsets",
    JSON.stringify(r.data?.notice?.reminder_offsets),
  );

  // Isolated group so reminder sends do not disturb earlier counts.
  r = await req("POST", "/groups", adminToken, { name: "Reminder Group" });
  const reminderGroupId = r.data?.group?.id;
  check(r.status === 200 && !!reminderGroupId, "Reminder test group created");
  const reminderPayload = {
    client_key: "remind-send-1",
    title: "Reminder exam",
    body: "Exam on 26 Dec.",
    deadline: "2026-12-26T10:00:00.000Z",
    reminder_offsets: [60, 30, 60],
    send_to_all: true,
  };
  r = await req("POST", `/groups/${reminderGroupId}/notices`, adminToken, reminderPayload);
  const reminderNoticeId = r.data?.notice?.id;
  check(
    r.status === 200 &&
      r.data.idempotent === false &&
      r.data.recipient_count === 1 &&
      !!reminderNoticeId,
    "Admin sends notice with duplicate unsorted reminder offsets",
    JSON.stringify(r.data),
  );
  check(
    JSON.stringify(r.data?.notice?.reminder_offsets) === JSON.stringify([30, 60]),
    "Worker returns deduplicated, ascending positive reminder offsets",
    JSON.stringify(r.data?.notice?.reminder_offsets),
  );
  const storedReminderRow = db
    .prepare("SELECT reminder_offsets FROM group_notices WHERE id = ?")
    .get(reminderNoticeId);
  check(
    storedReminderRow?.reminder_offsets === "[30,60]",
    "D1 stores normalized reminder_offsets JSON",
    JSON.stringify(storedReminderRow),
  );

  // Authorized recipient feed/detail and admin history surfaces.
  r = await req("GET", "/group-notices", adminToken);
  const reminderFeedNotice = (r.data?.notices ?? []).find((n) => n.id === reminderNoticeId);
  check(
    r.status === 200 &&
      JSON.stringify(reminderFeedNotice?.reminder_offsets) === JSON.stringify([30, 60]),
    "Recipient feed returns admin reminder_offsets",
    JSON.stringify(reminderFeedNotice?.reminder_offsets),
  );
  r = await req("GET", `/group-notices/${reminderNoticeId}`, adminToken);
  check(
    r.status === 200 &&
      JSON.stringify(r.data?.notice?.reminder_offsets) === JSON.stringify([30, 60]),
    "Recipient detail returns admin reminder_offsets",
    JSON.stringify(r.data?.notice?.reminder_offsets),
  );
  r = await req("GET", `/group-notices/${reminderNoticeId}`, bobToken);
  check(r.status === 404, "Non-recipient cannot fetch a notice's reminder offsets");
  r = await req("GET", `/groups/${reminderGroupId}/history`, adminToken);
  const reminderHistoryEntry = (r.data?.notices ?? []).find((n) => n.id === reminderNoticeId);
  check(
    r.status === 200 &&
      JSON.stringify(reminderHistoryEntry?.reminder_offsets) === JSON.stringify([30, 60]),
    "Admin history list returns reminder_offsets",
    JSON.stringify(r.data),
  );
  r = await req("GET", `/groups/${reminderGroupId}/history/${reminderNoticeId}`, adminToken);
  check(
    r.status === 200 &&
      JSON.stringify(r.data?.notice?.reminder_offsets) === JSON.stringify([30, 60]),
    "Admin history detail returns reminder_offsets",
    JSON.stringify(r.data?.notice?.reminder_offsets),
  );

  // Retry with the same client_key returns the original stored offsets, not
  // the changed payload, and creates no duplicate delivery.
  r = await req("POST", `/groups/${reminderGroupId}/notices`, adminToken, {
    ...reminderPayload,
    reminder_offsets: [5],
  });
  check(
    r.status === 200 &&
      r.data.idempotent === true &&
      r.data.notice.id === reminderNoticeId &&
      JSON.stringify(r.data.notice.reminder_offsets) === JSON.stringify([30, 60]),
    "Send replay returns the original stored reminder offsets",
    JSON.stringify(r.data),
  );
  check(
    db.prepare("SELECT COUNT(*) AS c FROM notice_deliveries WHERE notice_id = ?").get(reminderNoticeId).c === 1,
    "Reminder send replay creates no extra deliveries",
  );
  check(
    db.prepare("SELECT reminder_offsets FROM group_notices WHERE id = ?").get(reminderNoticeId)?.reminder_offsets === "[30,60]",
    "Reminder send replay leaves stored offsets unchanged",
  );

  // Empty/absent offsets on a deadline-less send remain backward compatible.
  r = await req("POST", `/groups/${reminderGroupId}/notices`, adminToken, {
    client_key: "remind-none-1",
    title: "No deadline",
    body: "Body",
    send_to_all: true,
  });
  check(
    r.status === 200 &&
      Array.isArray(r.data?.notice?.reminder_offsets) &&
      r.data.notice.reminder_offsets.length === 0,
    "Send without reminder_offsets defaults to an empty list",
    JSON.stringify(r.data),
  );
  r = await req("POST", `/groups/${reminderGroupId}/notices`, adminToken, {
    client_key: "remind-empty-1",
    title: "Explicit empty reminders",
    body: "Body",
    reminder_offsets: [],
    deadline: null,
    send_to_all: true,
  });
  check(
    r.status === 200 &&
      Array.isArray(r.data?.notice?.reminder_offsets) &&
      r.data.notice.reminder_offsets.length === 0,
    "Explicit empty reminder_offsets without a deadline is accepted",
    JSON.stringify(r.data),
  );

  const reminderNoticeCountBeforeInvalid = db
    .prepare("SELECT COUNT(*) AS c FROM group_notices WHERE group_id = ?")
    .get(reminderGroupId).c;
  const invalidReminderCases = [
    ["zero offset", { reminder_offsets: [0], deadline: "2026-12-26T10:00:00.000Z" }],
    ["negative offset", { reminder_offsets: [-30], deadline: "2026-12-26T10:00:00.000Z" }],
    ["fractional offset", { reminder_offsets: [30.5], deadline: "2026-12-26T10:00:00.000Z" }],
    ["string offset", { reminder_offsets: ["30"], deadline: "2026-12-26T10:00:00.000Z" }],
    ["non-array offsets", { reminder_offsets: "30", deadline: "2026-12-26T10:00:00.000Z" }],
    ["boolean offset", { reminder_offsets: [true], deadline: "2026-12-26T10:00:00.000Z" }],
    ["offsets without deadline", { reminder_offsets: [30] }],
  ];
  for (const [label, extra] of invalidReminderCases) {
    r = await req("POST", `/groups/${reminderGroupId}/notices`, adminToken, {
      client_key: `remind-invalid-${label}`,
      title: "Invalid reminder",
      body: "Body",
      send_to_all: true,
      ...extra,
    });
    check(r.status === 400, `Rejects ${label} reminder offsets (400)`, JSON.stringify(r));
  }
  const reminderNoticeCountAfterInvalid = db
    .prepare("SELECT COUNT(*) AS c FROM group_notices WHERE group_id = ?")
    .get(reminderGroupId).c;
  check(
    reminderNoticeCountAfterInvalid === reminderNoticeCountBeforeInvalid,
    "Invalid reminder sends create no notice rows",
  );

  // Unauthenticated checks.
  r = await req("GET", "/groups", null);
  check(r.status === 401, "Groups require authentication");
  r = await req("GET", "/group-notices", null);
  check(r.status === 401, "Group notices require authentication");

  console.log("\nLegacy notice authorization, JWT hardening, path decoding");
  const repBId = "class-rep-b";
  const repAllId = "class-rep-all";
  const stuAId = "class-stu-a";
  const stuBId = "class-stu-b";
  const otherClassId = "other-class-stu";
  const repBToken = await tokenFor(repBId);
  const repAllToken = await tokenFor(repAllId);
  const stuAToken = await tokenFor(stuAId);
  const stuBToken = await tokenFor(stuBId);
  const otherClassToken = await tokenFor(otherClassId);
  for (const [token, username] of [
    [repBToken, "rep_section_b"],
    [repAllToken, "rep_class_all"],
    [stuAToken, "student_section_a"],
    [stuBToken, "student_section_b"],
    [otherClassToken, "student_other_class"],
  ]) {
    r = await req("PUT", "/me", token, profileBody(username));
    check(r.status === 200, `Fixture profile ${username} created`);
  }
  const insertMembership = db.prepare(
    `INSERT INTO class_memberships (id, user_id, class_id, section_id, role)
     VALUES (?, ?, ?, ?, ?)`,
  );
  insertMembership.run("cm-rep-b", repBId, "CSE-AUTH", "B", "rep");
  insertMembership.run("cm-rep-all", repAllId, "CSE-AUTH", null, "rep");
  insertMembership.run("cm-stu-a", stuAId, "CSE-AUTH", "A", "student");
  insertMembership.run("cm-stu-b", stuBId, "CSE-AUTH", "B", "student");
  insertMembership.run("cm-other", otherClassId, "CSE-OTHER", "A", "student");

  // Server-derived publish targets.
  r = await req("GET", "/me", repBToken);
  check(
    r.status === 200 &&
      r.data.profile.can_publish === true &&
      JSON.stringify(r.data.profile.publish_targets) ===
        JSON.stringify([{ class_id: "CSE-AUTH", section_id: "B" }]),
    "GET /me reports section-only rep publish target",
    JSON.stringify(r.data.profile),
  );
  r = await req("GET", "/me", repAllToken);
  check(
    r.status === 200 &&
      JSON.stringify(r.data.profile.publish_targets) ===
        JSON.stringify([{ class_id: "CSE-AUTH", section_id: null }]),
    "GET /me reports class-wide rep publish target",
    JSON.stringify(r.data.profile),
  );
  db.prepare("UPDATE profiles SET role = 'rep' WHERE id = ?").run(stuAId);
  r = await req("PUT", "/me", stuAToken, {
    ...profileBody("student_section_a"),
    role: "rep",
  });
  check(r.status === 400, "PUT /me rejects client-supplied role (400)");
  check(
    db.prepare("SELECT role FROM profiles WHERE id = ?").get(stuAId)?.role === "rep" &&
      db.prepare("SELECT role FROM class_memberships WHERE id = ?").get("cm-stu-a")?.role === "student",
    "Editable profile role is not consulted for notice permissions",
  );
  db.prepare("UPDATE profiles SET role = 'student' WHERE id = ?").run(stuAId);

  const noticePayload = (title, audience, sectionId) => ({
    title,
    body: `${title} body`,
    class_id: "CSE-AUTH",
    audience,
    ...(sectionId ? { section_id: sectionId } : {}),
  });
  r = await req("POST", "/notices", repBToken, noticePayload("Section B lab", "section", "B"));
  const secBNoticeId = r.data?.notice?.id;
  check(r.status === 200 && !!secBNoticeId, "Section B rep can publish to own section", JSON.stringify(r.status + " " + JSON.stringify(r.data)));
  r = await req("POST", "/notices", repBToken, noticePayload("Other section", "section", "A"));
  check(r.status === 403, "Section B rep cannot publish to another section (403)", `${r.status}`);
  r = await req("POST", "/notices", repBToken, noticePayload("Class wide hijack", "class", null));
  check(r.status === 403, "Section rep cannot publish class-wide notice (403)", `${r.status}`);
  r = await req("POST", "/notices", repBToken, {
    ...noticePayload("Other class", "section", "B"),
    class_id: "CSE-OTHER",
  });
  check(r.status === 403, "Section rep cannot publish to another class (403)", `${r.status}`);
  r = await req("POST", "/notices", repAllToken, {
    ...noticePayload("Class rep section A", "section", "A"),
    class_id: "CSE-AUTH",
  });
  const secANoticeId = r.data?.notice?.id;
  check(r.status === 200 && !!secANoticeId, "Class-wide rep can publish to any section in class", `${r.status}`);
  r = await req("POST", "/notices", repAllToken, noticePayload("Class wide notice", "class", null));
  const classWideNoticeId = r.data?.notice?.id;
  check(r.status === 200 && r.data?.notice?.section_id === null && !!classWideNoticeId, "Class-wide rep can publish class-wide notice", JSON.stringify(r.data));
  r = await req("POST", "/notices", stuAToken, noticePayload("Student publish", "section", "A"));
  check(r.status === 403, "Student cannot publish notices (403)", `${r.status}`);

  r = await req("PUT", `/notices/${secBNoticeId}`, repBToken, noticePayload("Section B lab edited", "section", "B"));
  check(r.status === 200 && r.data?.notice?.title === "Section B lab edited", "Section rep can edit own-section notice", `${r.status}`);
  r = await req("PUT", `/notices/${secBNoticeId}`, repBToken, noticePayload("Section B retarget", "class", null));
  check(r.status === 403, "Section rep cannot retarget own notice to class-wide (403)", `${r.status}`);
  r = await req("PUT", `/notices/${classWideNoticeId}`, repBToken, noticePayload("Hijacked class edit", "class", null));
  check(r.status === 403, "Section rep cannot edit existing class-wide notice (403)", `${r.status}`);
  r = await req("PUT", `/notices/${secANoticeId}`, repBToken, noticePayload("Cross-section edit", "section", "A"));
  check(r.status === 403, "Section B rep cannot edit section A notice (403)", `${r.status}`);
  r = await req("PUT", `/notices/${classWideNoticeId}`, repAllToken, noticePayload("Class wide edited", "class", null));
  check(r.status === 200 && r.data?.notice?.title === "Class wide edited", "Class-wide rep can edit class-wide notice", `${r.status}`);
  r = await req("POST", "/notices", repAllToken, noticePayload("Class rep to retarget", "section", "B"));
  const classRepSectionNoticeId = r.data?.notice?.id;
  r = await req("PUT", `/notices/${classRepSectionNoticeId}`, repAllToken, noticePayload("Retargeted class-wide", "class", null));
  check(r.status === 200 && r.data?.notice?.section_id === null, "Class-wide rep can retarget section notice to class-wide", `${r.status}`);
  await req("PUT", `/notices/${classRepSectionNoticeId}`, repAllToken, noticePayload("Restored section B", "section", "B"));

  // Read visibility: class-wide members read section notices; students only
  // see their own section plus class-wide notices.
  r = await req("GET", "/notices", repAllToken);
  let ids = (r.data?.notices ?? []).map((n) => n.id);
  check(
    r.status === 200 &&
      ids.includes(secBNoticeId) &&
      ids.includes(secANoticeId) &&
      ids.includes(classWideNoticeId),
    "Class-wide member sees section-scoped and class-wide notices",
    JSON.stringify(ids),
  );
  r = await req("GET", `/notices/${secBNoticeId}`, repAllToken);
  check(r.status === 200 && r.data?.notice?.id === secBNoticeId, "Class-wide member can read section-scoped notice detail", `${r.status}`);
  r = await req("GET", "/notices", stuAToken);
  ids = (r.data?.notices ?? []).map((n) => n.id);
  check(
    r.status === 200 &&
      ids.includes(secANoticeId) &&
      ids.includes(classWideNoticeId) &&
      !ids.includes(secBNoticeId),
    "Section A student sees own-section and class-wide notices only",
    JSON.stringify(ids),
  );
  r = await req("GET", "/notices", stuBToken);
  ids = (r.data?.notices ?? []).map((n) => n.id);
  check(
    r.status === 200 &&
      ids.includes(secBNoticeId) &&
      ids.includes(classWideNoticeId) &&
      !ids.includes(secANoticeId),
    "Section B student sees own-section and class-wide notices only",
    JSON.stringify(ids),
  );
  r = await req("GET", "/notices", otherClassToken);
  check(r.status === 200 && (r.data?.notices ?? []).length === 0, "Other-class student sees no CSE-AUTH notices");
  r = await req("GET", `/notices/${secBNoticeId}`, stuAToken);
  check(r.status === 404, "Other-section student gets 404 for section-scoped notice detail");
  r = await req("GET", `/notices/${classWideNoticeId}`, otherClassToken);
  check(r.status === 404, "Other-class student gets 404 for class-wide notice detail");

  // JWT hardening: wrong role rejected, errors are generic, malformed paths 404.
  const anonRoleToken = await tokenFor("legacy-user", { role: "anon" });
  r = await req("GET", "/me", anonRoleToken);
  check(r.status === 401, "JWT with role=anon is rejected (401)", `${r.status}`);
  const serviceRoleToken = await tokenFor("legacy-user", { role: "service_role" });
  r = await req("GET", "/me", serviceRoleToken);
  check(r.status === 401, "JWT with role=service_role is rejected (401)", `${r.status}`);
  const expiredToken = await tokenFor("legacy-user", {
    __exp: Math.floor(Date.now() / 1000) - 60,
  });
  r = await req("GET", "/me", expiredToken);
  check(
    r.status === 401 &&
      typeof r.data?.error === "string" &&
      !/expired|jwt|signature|issuer|audience|payload/i.test(r.data.error),
    "Expired JWT gets generic 401 error without verification details",
    JSON.stringify(r.data),
  );
  r = await req("GET", "/notices", null);
  check(
    r.status === 401 &&
      typeof r.data?.error === "string" &&
      !/authorization|bearer|token/i.test(r.data.error),
    "Missing bearer token gets generic 401 error",
    JSON.stringify(r.data),
  );
  r = await req("GET", "/groups/%E0%A4%A", adminToken);
  check(r.status === 404, "Malformed percent-encoding in group detail returns 404, not 500", `${r.status}`);
  r = await req("POST", "/groups/%E0%A4%A/invite", adminToken);
  check(r.status === 404, "Malformed percent-encoding in invite route returns 404, not 500", `${r.status}`);
  r = await req("GET", "/group-notices/%E0%A4%A", adminToken);
  check(r.status === 404, "Malformed percent-encoding in group notice route returns 404, not 500", `${r.status}`);
  r = await req("PUT", "/groups/%E0%A4%A/members/%E0%A4%A", adminToken, { role: "member" });
  check(r.status === 404, "Malformed percent-encoding in member route returns 404, not 500", `${r.status}`);

  console.log(`\n${passed} checks passed, ${failures.length} failed`);
  if (failures.length) {
    for (const f of failures) console.log(`  FAILED: ${f}`);
    process.exitCode = 1;
  }
}

async function waitForHealth() {
  const deadline = Date.now() + 30000;
  while (Date.now() < deadline) {
    try {
      const res = await fetch(base + "/health");
      if (res.ok) return await res.json();
    } catch {
      // not ready yet
    }
    await new Promise((r) => setTimeout(r, 300));
  }
  return null;
}

try {
  await main();
} catch (e) {
  console.error("Test harness error:", e);
  process.exitCode = 1;
} finally {
  if (worker) worker.kill("SIGTERM");
  if (jwksServer) jwksServer.close();
  if (fcmServer) fcmServer.close();
  try {
    rmSync(persistDir, { recursive: true, force: true });
  } catch {
    // ignore cleanup
  }
}
