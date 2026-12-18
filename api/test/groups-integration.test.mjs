// Integration tests for NID, groups, targeted delivery, and idempotency.
// Runs the real Worker locally with wrangler dev + local D1 and a local JWKS
// server issuing ES256 Supabase-shaped test tokens. Never touches remote D1.
import http from "node:http";
import { spawn, spawnSync } from "node:child_process";
import { mkdtempSync, readdirSync, statSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { DatabaseSync } from "node:sqlite";
import { generateKeyPair, exportJWK, SignJWT } from "jose";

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

  const tokenFor = async (sub) =>
    new SignJWT({ role: "authenticated" })
      .setProtectedHeader({ alg: "ES256", kid: "test-key" })
      .setIssuer(issuer)
      .setAudience("authenticated")
      .setSubject(sub)
      .setIssuedAt()
      .setExpirationTime("1h")
      .sign(privateKey);

  const adminId = "admin-user";
  const bobId = "bob-user";
  const carolId = "carol-user";
  const daveId = "dave-user";
  const adminToken = await tokenFor(adminId);
  const bobToken = await tokenFor(bobId);
  const carolToken = await tokenFor(carolId);
  const daveToken = await tokenFor(daveId);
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

  // Unauthenticated checks.
  r = await req("GET", "/groups", null);
  check(r.status === 401, "Groups require authentication");
  r = await req("GET", "/group-notices", null);
  check(r.status === 401, "Group notices require authentication");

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
  try {
    rmSync(persistDir, { recursive: true, force: true });
  } catch {
    // ignore cleanup
  }
}
