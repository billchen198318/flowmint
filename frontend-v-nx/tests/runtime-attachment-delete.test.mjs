import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import test from "node:test";
import vm from "node:vm";
import { transform } from "esbuild";
import { ref } from "vue";

const source = await readFile(new URL("../composables/useRuntimeAttachments.ts", import.meta.url), "utf8");
const { code } = await transform(source, {
  loader: "ts", format: "cjs",
  define: { "import.meta.env.VITE_SUCCESS_FLAG": '"Y"' },
});

function fixture(type) {
  const request = Promise.withResolvers();
  const warnings = [];
  const sandbox = {
    module: { exports: {} },
    require: () => ({ ref, toast: { warning: message => warnings.push(message) } }),
    useApi: () => request.promise,
  };
  vm.runInNewContext(code, sandbox);
  const items = [{ proof: ["a"] }, { proof: ["b", "c"] }];
  const runtime = sandbox.module.exports.useRuntimeAttachments({
    tenantId: ref("QA"),
    getFormInstance: () => ({ submission: { data: { items } } }),
  });
  runtime.prepareAttachmentFields({ components: [
    { type, key: "items", components: [{ type: "file", key: "proof" }] },
  ] });
  runtime.uploadSessionId.value = "session";
  runtime.refreshAttachmentFields();
  const files = runtime.attachmentFiles;
  items.forEach((row, index) => {
    files.value[`items.${index}.proof`] = row.proof.map(attachmentId => ({ attachmentId }));
  });
  const remove = index => {
    const field = runtime.attachmentFields.value[index];
    return runtime.deleteAttachment(field, files.value[field.stateKey][0]);
  };
  const ids = () => Object.values(files.value).flat().map(file => file.attachmentId).sort();
  return { runtime, items, request, remove, ids, warnings };
}

for (const type of ["datagrid", "editgrid"]) {
  for (const index of [0, 1]) {
    test(`${type} removes only the confirmed file after row ${index} disappears`, async () => {
      const { runtime, items, request, remove, ids } = fixture(type);
      const pending = remove(index);
      items.splice(index, 1);
      runtime.refreshAttachmentFields();
      request.resolve({ success: "Y" });
      await pending;
      runtime.refreshAttachmentFields();
      assert.deepEqual(items[0].proof, index === 0 ? ["b", "c"] : ["a"]);
      assert.deepEqual(ids(), index === 0 ? ["b", "c"] : ["a", "c"]);
      const orphans = Array.from(runtime.attachmentFields.value)
        .filter(field => field.orphaned).map(field => field.stateKey);
      assert.deepEqual(orphans, index === 0 ? [] : ["orphan:c"]);
    });
  }

  test(type + " resolves the current row even before the next change event", async () => {
    const { items, request, remove, ids } = fixture(type);
    const pending = remove(1);
    items.reverse();
    request.resolve({ success: "Y" });
    await pending;
    assert.deepEqual(Array.from(items[0].proof), ["c"]);
    assert.deepEqual(items[1].proof, ["a"]);
    assert.deepEqual(ids(), ["a", "c"]);
  });

  test(type + " failed delete keeps the cleanup prompt", async () => {
    const { runtime, items, request, remove, ids, warnings } = fixture(type);
    const pending = remove(0);
    items.shift();
    runtime.refreshAttachmentFields();
    request.resolve({ success: "N", message: "failed" });
    await pending;
    assert.deepEqual(warnings, ["failed"]);
    assert.deepEqual(ids(), ["a", "b", "c"]);
    assert.equal(runtime.attachmentFields.value.at(-1).stateKey, "orphan:a");
  });
}

test("task removal is staged and batch renewal keeps retained formal files", async () => {
  const calls = [];
  const sandbox = {
    module: { exports: {} },
    require: () => ({ ref, toast: { warning() {} } }),
    useApi: async path => {
      calls.push(path);
      return { success: "Y", value: { uploadSessionId: "renewed" } };
    },
  };
  vm.runInNewContext(code, sandbox);
  const data = { proof: [{ attachmentId: "old" }, { attachmentId: "keep" }], locked: ["other"] };
  const runtime = sandbox.module.exports.useRuntimeAttachments({
    tenantId: ref("A01"), selectedForm: ref({ formId: "form", formVersionNo: 1 }),
    getFormInstance: () => ({ submission: { data } }),
    taskAttachments: ref(["old", "keep", "other"].map(attachmentId => ({ attachmentId }))),
  });
  runtime.prepareAttachmentFields({ components: [
    { type: "file", key: "proof" },
    { type: "file", key: "locked", disabled: true },
    { type: "file", key: "hidden", hidden: true },
  ] });
  runtime.refreshAttachmentFields();
  assert.deepEqual(Array.from(runtime.attachmentFields.value, field => field.key), ["proof"]);
  await runtime.deleteAttachment(runtime.attachmentFields.value[0], { attachmentId: "old" });
  assert.deepEqual(calls, []);
  assert.deepEqual(Array.from(data.proof), ["keep"]);
  data.proof.push("temporary");
  runtime.attachmentFiles.value.proof.push({ attachmentId: "temporary" });
  await runtime.createUploadBatch(true);
  assert.deepEqual(calls, ["/fm/attachments/sessions"]);
  assert.deepEqual(Array.from(data.proof), ["keep"]);
  assert.deepEqual(data.locked, ["other"]);
  assert.equal(runtime.attachmentFiles.value.proof[0].attachmentId, "keep");
});

const submitSource = await readFile(new URL("../composables/useRuntimeSubmit.ts", import.meta.url), "utf8");
const submitCode = await transform(submitSource, {
  loader: "ts", format: "cjs",
  define: { "import.meta.env.VITE_SUCCESS_FLAG": '"Y"' },
});

for (const type of ["datagrid", "editgrid"]) {
  test(type + " immediate submit waits for confirmed deletion and preserves the surviving row", async () => {
    const { runtime, items, request, remove } = fixture(type);
    const sent = [];
    const sandbox = {
      module: { exports: {} },
      require: () => ({
        ref, toast: { warning() {}, success() {} },
        FLOWMINT_SYSTEM_FIELDS: { applicantAccount: "applicant" },
        withoutFlowmintDisplayFields: data => data,
      }),
      useApi: async (_, { body }) => {
        sent.push(structuredClone(body.formData));
        return { success: "Y", value: {} };
      },
    };
    vm.runInNewContext(submitCode.code, sandbox);
    const form = { checkValidity: () => true, submission: { data: { items } } };
    runtime.uploadBatchExpiresDate.value = new Date(Date.now() + 600000).toISOString();
    const { submit } = sandbox.module.exports.useRuntimeSubmit({
      ...runtime, canSubmitDataActions: () => true, tenantId: ref("QA"), ownerAccount: ref("user"), idempotencyKey: ref("key"),
      processDefId: ref("process"), processVersionNo: ref(1), result: ref(null), formDirty: ref(true),
      selectedForm: ref({ formId: "form", formVersionNo: 1 }),
      getFormInstance: () => form, getScriptRunner: () => null,
    });
    const pending = remove(0);
    await submit();
    assert.equal(sent.length, 0);
    items.shift();
    await submit();
    assert.equal(sent.length, 0);
    request.resolve({ success: "Y" });
    await pending;
    await submit();
    assert.deepEqual(sent, [{ items: [{ proof: ["b", "c"] }] }]);
    assert.deepEqual(runtime.attachmentFiles.value["items.0.proof"].map(file => file.attachmentId).join(), "b,c");
  });
}
