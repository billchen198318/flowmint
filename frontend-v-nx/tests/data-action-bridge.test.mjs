import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import test from "node:test";
import vm from "node:vm";
import { ref } from "vue";
import { transform } from "esbuild";

async function load(name, dependencies) {
  const source = await readFile(new URL("../composables/" + name + ".ts", import.meta.url), "utf8");
  const { code } = await transform(source, {
    loader: "ts", format: "cjs",
    define: { "import.meta.env": JSON.stringify({ VITE_SUCCESS_FLAG: "Y", VITE_API_URL: "" }) },
  });
  const module = { exports: {} };
  vm.runInNewContext(code, { module, Error, useApi: dependencies.useApi, require: () => dependencies });
  return module.exports;
}

test("missing response field warns about retained values and blocks submission until corrected retry", async () => {
  const events = [];
  const requests = [];
  const errors = [];
  const states = [];
  const actions = await load("useFormDataAction", {
    getAxiosInstance: () => ({
      post: async (_, { sku }) => {
        requests.push(sku);
        const response = sku === "B" ? { name: "new", unitPrice: 0 } : { name: "partial" };
        return { data: { success: "Y", value: { data: response } } };
      },
    }),
  });
  const bridge = await load("useFormioDataActionBridge", {
    ...actions, escapeQifuHtmlMsg: text => text,
    toast: { error: message => { errors.push(message); events.push("error"); }, success: () => events.push("success"),
      warning: () => events.push("warning") },
  });
  let lookup;
  const data = { sku: "A", unitPrice: 100, name: "old" };
  const form = { submission: { data }, on: (_, handler) => { lookup = handler; },
    setSubmission: async ({ data }) => states.push([data.state, data.error]) };
  const detach = bridge.useFormioDataActionBridge().attach(form, "A01", {
    dataActions: [{ event: "lookup", actionCode: "PRICE", statusTarget: "state",
      requestMapping: { sku: "sku" },
      errorTarget: "error", responseMapping: { name: "name", unitPrice: "unitPrice" } }],
  }, async event => { events.push(event); });
  await lookup();
  assert.equal(data.state, "ERROR");
  assert.match(data.error, /回填失敗.*unitPrice/);
  assert.equal(data.name, "old");
  assert.equal(data.unitPrice, 100);
  assert.deepEqual(events, ["onDataActionError", "error"]);
  assert.deepEqual(errors, [data.error]);
  assert.match(data.error, /保留原值.*重新查詢/);
  assert.equal(detach.canSubmit(), false);
  data.sku = "B";
  await lookup();
  assert.deepEqual(requests, ["A", "B"]);
  assert.deepEqual(states, [["RUNNING", ""], ["ERROR", errors[0]], ["RUNNING", ""], ["SUCCESS", ""]]);
  assert.equal(detach.canSubmit(), true);
  assert.equal(data.state, "SUCCESS");
  assert.equal(data.error, "");
  assert.equal(data.name, "new");
  assert.equal(data.unitPrice, 0);
  assert.deepEqual(events, ["onDataActionError", "error", "warning", "onDataActionSuccess", "success"]);
  detach();
});

test("rapid mapped edits submit only the latest amount after the lookup settles", async () => {
  const calls = [];
  const sent = [];
  const started = Promise.withResolvers();
  const first = Promise.withResolvers();
  const toast = { success() {}, warning() {}, error: assert.fail };
  const actions = await load("useFormDataAction", {
    getAxiosInstance: () => ({
      post: async (_, { price }) => {
        calls.push(price);
        started.resolve();
        if (calls.length === 1) await first.promise;
        return { data: { success: "Y", value: { data: { amount: price } } } };
      },
    }),
  });
  const bridge = await load("useFormioDataActionBridge", {
    ...actions, toast, escapeQifuHtmlMsg: text => text,
  });
  const submitter = await load("useRuntimeSubmit", {
    ref, toast, FLOWMINT_SYSTEM_FIELDS: { applicantAccount: "applicant" },
    withoutFlowmintDisplayFields: data => data,
    useApi: async (_, { body }) => {
      sent.push(body.formData.amount);
      return { success: "Y", value: {} };
    },
  });
  let lookup;
  const writes = [];
  const data = { price: 49, set amount(value) { writes.push(value); }, get amount() { return writes.at(-1); } };
  const form = { submission: { data }, checkValidity: () => true, on: (_, fn) => { lookup = fn; } };
  const detach = bridge.useFormioDataActionBridge().attach(form, "QA", {
    dataActions: [{ event: "lookup", actionCode: "PRICE", requestMapping: { price: "price" },
      responseMapping: { amount: "amount" }, statusTarget: "state" }],
  });
  const { submit } = submitter.useRuntimeSubmit({
    tenantId: ref("QA"), ownerAccount: ref("user"), idempotencyKey: ref("key"),
    processDefId: ref("QA_GATEWAY"), processVersionNo: ref(1), result: ref(null), formDirty: ref(true),
    selectedForm: ref({ formId: "form", formVersionNo: 1 }), uploadSessionId: ref(""),
    uploadBatchExpiresDate: ref(""), attachmentFiles: ref({}), attachmentFields: ref([]),
    pendingDeletes: ref(0), refreshAttachmentFields() {}, canSubmitDataActions: detach.canSubmit,
    getFormInstance: () => form, getScriptRunner: () => null,
  });
  const pending = lookup();
  await started.promise;
  data.price = 50;
  await lookup();
  data.price = 100;
  await lookup();
  await lookup();
  await submit();
  assert.deepEqual(sent, []);
  first.resolve();
  await pending;
  assert.deepEqual(calls, [49, 100]);
  assert.deepEqual(writes, [100]);
  await submit();
  assert.deepEqual(sent, [100]);
  detach();
});

test("an edit without another lookup discards the old result and requires a fresh lookup", async () => {
  const started = Promise.withResolvers();
  const gate = Promise.withResolvers();
  const actions = await load("useFormDataAction", {
    getAxiosInstance: () => ({
      post: async (_, { price }) => {
        started.resolve();
        await gate.promise;
        return { data: { success: "Y", value: { data: { amount: price } } } };
      },
    }),
  });
  const bridge = await load("useFormioDataActionBridge", {
    ...actions, toast: { warning() {}, success() {}, error: assert.fail }, escapeQifuHtmlMsg: text => text,
  });
  let lookup;
  const form = { submission: { data: { price: 100 } }, on: (_, fn) => { lookup = fn; } };
  const detach = bridge.useFormioDataActionBridge().attach(form, "QA", {
    dataActions: [{ event: "lookup", actionCode: "PRICE", requestMapping: { price: "price" },
      responseMapping: { amount: "amount" }, statusTarget: "state" }],
  });
  const pending = lookup();
  await started.promise;
  form.submission = { data: { price: 49 } };
  gate.resolve();
  await pending;
  assert.equal(form.submission.data.amount, undefined);
  assert.equal(form.submission.data.state, "ERROR");
  assert.equal(detach.canSubmit(), false);
  await lookup();
  assert.equal(form.submission.data.amount, 49);
  assert.equal(detach.canSubmit(), true);
  detach();
});
