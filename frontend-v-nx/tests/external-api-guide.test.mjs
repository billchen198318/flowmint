import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import test from "node:test";
import vm from "node:vm";

const page = await readFile(new URL("../pages/fm_prog010d0003/index.vue", import.meta.url), "utf8");
const snippet = page.slice(page.indexOf("const copyCurl ="), page.indexOf("const load ="));
const externalPrefix = "/api/fm/external/v1";

async function copy(path, backendBase = "") {
  let command;
  await vm.runInNewContext(snippet + "\ncopyCurl()", {
    selected: { value: { path: externalPrefix + path } },
    externalPrefix, backendBase,
    window: { location: { origin: "https://ui.example" } },
    navigator: { clipboard: { writeText: text => { command = text; } } },
    toast: { success() {} },
  });
  return command;
}

test("submit template uses the API server, a fresh timestamp and placeholders", async () => {
  const start = Date.now();
  const command = await copy("/runtime/requests/submit", "https://api.example");
  assert.ok(command.includes("https://api.example/api/fm/external/v1/runtime/requests/submit"));
  assert.ok(command.includes("Authorization: Bearer {YOUR_API_KEY}"));
  assert.ok(command.includes("Idempotency-Key: {YOUR_IDEMPOTENCY_KEY}"));
  const { requestTime, data } = JSON.parse(command.match(/--data '([^']+)'/)[1]);
  assert.ok(Date.parse(requestTime) >= start && Date.parse(requestTime) <= Date.now());
  assert.deepEqual(Object.keys(data).sort(), [
    "applicantAccount", "formId", "initiatorAccount", "processDefId", "submission",
  ]);
});

test("query template uses the current origin and omits the submit key", async () => {
  const command = await copy("/runtime/requests/status");
  assert.ok(command.includes("https://ui.example/api/fm/external/v1/runtime/requests/status"));
  assert.ok(!command.includes("Idempotency-Key"));
});
