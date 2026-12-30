import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import test from "node:test";
import vm from "node:vm";
import { transform } from "esbuild";
import { ref } from "vue";

test("two forms keep their upload batches when the second submits during the first validation", async () => {
  const requests = [];
  const sandbox = {
    module: { exports: {} },
    require: () => ({
      ref, toast: { success() {} },
      FLOWMINT_SYSTEM_FIELDS: { applicantAccount: "applicant" },
      withoutFlowmintDisplayFields: data => data,
    }),
    useApi: async (url, { headers, body }) => {
      requests.push([url, headers["Idempotency-Key"], body.ownerAccount,
        body.uploadSessionId, ...body.formData.proof]);
      return { success: "Y", value: {} };
    },
  };
  async function load(name) {
    const source = await readFile(new URL("../composables/" + name + ".ts", import.meta.url), "utf8");
    const { code } = await transform(source, {
      loader: "ts", format: "cjs", define: { "import.meta.env.VITE_SUCCESS_FLAG": '"Y"' },
    });
    vm.runInNewContext(code, { ...sandbox });
    return sandbox.module.exports[name];
  }
  const attachments = await load("useRuntimeAttachments");
  const submitter = await load("useRuntimeSubmit");
  const gate = Promise.withResolvers();
  function tab(id) {
    const form = { checkValidity: () => true, submission: { data: { proof: ["file-" + id] } } };
    const options = { tenantId: ref("QA"), getFormInstance: () => form };
    const batch = attachments(options);
    batch.uploadSessionId.value = "session-" + id;
    batch.uploadBatchExpiresDate.value = new Date(Date.now() + 600000).toISOString();
    batch.attachmentFiles.value = { proof: [{ attachmentId: "file-" + id }] };
    const runner = () => gate.promise;
    return submitter({
      ...options, ...batch, canSubmitDataActions: () => true, ownerAccount: ref("user"), idempotencyKey: ref(id),
      selectedForm: ref({ formId: "form", formVersionNo: 1 }),
      processDefId: ref("process"), processVersionNo: ref(1),
      result: ref(null), formDirty: ref(true), getScriptRunner: () => id === "A" ? runner : null,
    });
  }
  const a = tab("A");
  const b = tab("B");
  const pending = a.submit();
  await b.submit();
  gate.resolve(true);
  await pending;
  assert.deepEqual(requests, [
    ["/fm/requests/submit", "B", "user", "session-B", "file-B"],
    ["/fm/requests/submit", "A", "user", "session-A", "file-A"],
  ]);
});
