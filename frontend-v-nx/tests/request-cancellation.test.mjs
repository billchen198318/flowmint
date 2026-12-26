import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import test from "node:test";
import { parse } from "@vue/compiler-sfc";
import { compile, createSSRApp } from "vue";
import { renderToString } from "vue/server-renderer";

const source = await readFile(new URL("../pages/requests/[id].vue", import.meta.url), "utf8");
const render = compile(parse(source).descriptor.template.content);

async function controls(userId, initiatorAccount, instanceStatus = "RUNNING") {
  const request = { ownerAccount: "owner", initiatorAccount, instanceStatus };
  const app = createSSRApp({
    render,
    components: { ProcessProgressModal: { render: () => null } },
    setup: () => ({
      baseStore: { userId }, detail: { request, snapshots: [], actions: [] },
      loading: false, processProgressMounted: false, attachments: [], selectedSnapshot: null,
      withdrawing: false, cancelling: false, cancelReason: "", withdrawReason: "",
      openProcessProgress() {}, withdraw() {}, cancel() {}, handleFormAttachmentClick() {},
    }),
  });
  const html = await renderToString(app);
  return [...html.matchAll(/id="(withdrawReason|cancelReason)"/g)].map(match => match[1]);
}

test("proxy starter can cancel while only the applicant may withdraw", async () => {
  assert.deepEqual(await controls("proxy", "proxy"), ["cancelReason"]);
  assert.deepEqual(await controls("owner", "proxy"), ["withdrawReason"]);
  assert.deepEqual(await controls("other", "proxy"), []);
});

test("self-submission has only withdrawal and cancelled requests have no controls", async () => {
  assert.deepEqual(await controls("owner", "owner"), ["withdrawReason"]);
  for (const user of ["proxy", "owner"]) {
    assert.deepEqual(await controls(user, "proxy", "CANCELLED"), []);
  }
});
