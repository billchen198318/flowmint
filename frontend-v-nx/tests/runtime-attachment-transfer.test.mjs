import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import test from "node:test";
import vm from "node:vm";
import { transform } from "esbuild";
import { ref } from "vue";

const source = await readFile(new URL("../composables/useRuntimeAttachments.ts", import.meta.url), "utf8");
const { code } = await transform(source, {
  loader: "ts", format: "cjs", define: { "import.meta.env.VITE_SUCCESS_FLAG": '"Y"' },
});

function fixture(useApi) {
  const warnings = [], downloads = [], released = [];
  const sandbox = {
    module: { exports: {} }, useApi, Blob, FormData,
    require: () => ({ ref, toast: { warning: message => warnings.push(message), success() {} } }),
    URL: {
      createObjectURL: blob => { downloads.push(blob); return "blob:test"; },
      revokeObjectURL: url => released.push(url),
    },
    document: { createElement: () => ({ click() { downloads.push(this.download); } }) },
  };
  vm.runInNewContext(code, sandbox);
  return { ...sandbox.module.exports, warnings, downloads, released };
}

test("upload interruption clears busy state and allows the same file to be selected again", async () => {
  let calls = 0;
  const { useRuntimeAttachments, warnings } = fixture(async (_, { body }) => {
    calls++;
    if (calls === 1) throw new Error("connection reset");
    assert.equal(body.get("file").name, "quote.pdf");
    return { success: "Y", value: { attachmentId: "retry" } };
  });
  const form = { submission: { data: { proof: [] } } };
  const runtime = useRuntimeAttachments({ tenantId: ref("T"), getFormInstance: () => form });
  runtime.prepareAttachmentFields({ components: [{ type: "file", key: "proof" }] });
  runtime.uploadSessionId.value = "batch";
  const field = runtime.attachmentFields.value[0];
  const input = { files: [new File(["quote"], "quote.pdf")], value: "quote.pdf" };
  await runtime.uploadAttachment(field, { target: input });
  assert.equal(input.value, "");
  assert.equal(runtime.uploadingField.value, "");
  assert.deepEqual(form.submission.data.proof, []);
  assert.match(warnings[0], /檢查連線後重試/);
  input.value = "quote.pdf";
  await runtime.uploadAttachment(field, { target: input });
  assert.equal(calls, 2);
  assert.equal(warnings.length, 1);
  assert.deepEqual([...form.submission.data.proof], ["retry"]);
});

test("failed and short downloads never trigger a save, retry saves the intact blob once", async () => {
  let calls = 0;
  const full = new Blob(["quote"]);
  const { downloadFormalAttachment, warnings, downloads, released } = fixture(async (url, options) => {
    assert.equal(options.headers["X-FlowMint-Tenant"], "T");
    assert.equal(url, "/fm/attachments/file/download");
    if (++calls === 1) throw new Error("connection reset");
    return calls === 2 ? full.slice(0, 2) : full;
  });
  const file = { attachmentId: "file", fileName: "quote.pdf", fileSize: full.size };
  await downloadFormalAttachment("T", file);
  await downloadFormalAttachment("T", file);
  assert.deepEqual(downloads, []);
  assert.match(warnings[0], /重新下載/);
  assert.match(warnings[1], /不完整.*重新下載/);
  await downloadFormalAttachment("T", file);
  assert.deepEqual(downloads, [full, "quote.pdf"]);
  assert.deepEqual(released, ["blob:test"]);
  assert.equal(warnings.length, 2);
});
