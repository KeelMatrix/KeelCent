// pipe a short-lived Google Cloud access token over stdin. Never pass it as a command argument.
import { readFileSync } from "node:fs";

async function provision() {
  const project = process.argv[2];
  if (!/^[a-z][a-z0-9-]{4,28}[a-z0-9]$/.test(project ?? "") || process.stdin.isTTY) {
    throw new Error("Usage: gcloud auth print-access-token | node security/admin.mjs PROJECT_ID");
  }
  const token = readFileSync(0, "utf8").trim();
  if (!token || /\s/.test(token)) throw new Error("Expected one access token on stdin");

  async function api(url, body, allowAbsent = false) {
    const result = await fetch(url, {
      method: body ? "POST" : "GET",
      redirect: "error",
      headers: { Authorization: "Bearer " + token, "Content-Type": "application/json" },
      body: body && JSON.stringify(body)
    });
    if (allowAbsent && result.status === 404) return null;
    if (!result.ok) throw new Error(new URL(url).hostname + " returned HTTP " + result.status);
    return result.json();
  }

  const identity = await api("https://www.googleapis.com/oauth2/v3/userinfo");
  if (!identity.email || !identity.sub || identity.email_verified !== true) {
    throw new Error("A verified Google user is required");
  }
  const policy = await api("https://cloudresourcemanager.googleapis.com/v1/projects/" + project + ":getIamPolicy",
    { options: { requestedPolicyVersion: 3 } });
  if (!policy.bindings?.some(b => b.role === "roles/owner" && !b.condition &&
      b.members.includes("user:" + identity.email))) {
    throw new Error("Requires a direct unconditional project owner binding");
  }

  const collection = "https://firestore.googleapis.com/v1/projects/" + project +
    "/databases/(default)/documents/instance";
  const path = collection + "/administrator";
  const existing = await api(path, undefined, true);
  if (existing === null) {
    // createDocument fails atomically if a concurrent operator created the marker.
    await api(collection + "?documentId=administrator",
      { fields: { googleSubject: { stringValue: identity.sub } } });
  }
  const confirmed = await api(path);
  if (confirmed.fields?.googleSubject?.stringValue !== identity.sub) {
    throw new Error("Different administrator already configured. No replacement attempted.");
  }
  console.log("Verified administrator for " + project);
}

provision().catch(error => {
  console.error(error.message);
  process.exitCode = 1;
});
