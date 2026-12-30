import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import test from "node:test";
import vm from "node:vm";
import { transform } from "esbuild";
import { computed, nextTick, ref, watch } from "vue";

const ok = value => ({ success: "Y", value });
const flush = () => new Promise(resolve => setImmediate(resolve));

async function load(path, useApi, expose = "") {
  let source = await readFile(new URL("../" + path, import.meta.url), "utf8");
  if (expose) source = source.split("<script setup lang=\"ts\">")[1].split("</script>")[0]
    + "\nexport { " + expose + " };";
  const { code } = await transform(source, {
    loader: "ts", format: "cjs", define: { "import.meta.env.VITE_SUCCESS_FLAG": '"Y"' },
  });
  const module = { exports: {} };
  const deps = {
    computed, ref, watch, useBaseStore: () => ({ userId: "user" }), onMounted() {}, useRoute: () => ({ query: {} }),
    PageConstants: { eventNamespace: "/history" }, toast: { warning: assert.fail, success() {} },
    FLOWMINT_SYSTEM_FIELDS: { applicantAccount: "applicant" }, withoutFlowmintDisplayFields: data => data,
  };
  vm.runInNewContext(code, { module, useApi, definePageMeta() {}, require: () => deps });
  return module.exports;
}

test("history clears old rows and ignores a late response after switching companies", async () => {
  const pending = [];
  const history = await load("pages/fm_prog007d0004/index.vue", (_, { headers }) => {
    const request = Promise.withResolvers();
    pending.push({ ...request, tenant: headers["X-FlowMint-Tenant"] });
    return request.promise;
  }, "tenantId,items,totalCount,totalPages,loading,load");
  const page = id => ok({ items: [{ id }], totalCount: 31, totalPages: 2 });
  history.tenantId.value = "A";
  await nextTick();
  pending[0].resolve(page("first"));
  await flush();
  const late = history.load();
  history.tenantId.value = "B";
  await nextTick();
  const during = [history.items.value.length, history.totalCount.value, history.totalPages.value];
  pending[2].resolve(page("B"));
  await flush();
  pending[1].resolve(page("A"));
  await late;
  assert.deepEqual(pending.map(r => r.tenant), ["A", "A", "B"]);
  assert.equal(history.items.value[0].id, "B");
  assert.deepEqual(during, [0, 0, 1]);
  assert.equal(history.loading.value, false);
});

test("same account keeps applicant options, catalog and submit results local to each tab", async () => {
  const delayed = Promise.withResolvers();
  const submissions = [];
  let delay = false;
  const api = async (url, { headers, body }) => {
    const tenant = headers["X-FlowMint-Tenant"];
    if (url.endsWith("/tenants")) return ok([{ tenantId: "A" }, { tenantId: "B" }]);
    if (url.endsWith("/applicants")) return ok([{ account: "user", self: true }, { account: tenant }]);
    if (url.endsWith("/catalog")) {
      if (delay && tenant === "B") return delayed.promise;
      return ok([{ processDefId: "shared", processName: tenant }]);
    }
    assert.equal(url, "/fm/requests/submit");
    submissions.push([tenant, body.ownerAccount, body.formData.amount, headers["Idempotency-Key"]]);
    return ok({ documentNumber: tenant });
  };
  const { useProcessStartCatalog } = await load("composables/useProcessStartCatalog.ts", api);
  const { useRuntimeSubmit } = await load("composables/useRuntimeSubmit.ts", api);
  const a = useProcessStartCatalog("user");
  const b = useProcessStartCatalog("user");
  await Promise.all([a.initialize("A", "user"), b.initialize("B", "user")]);
  await flush();
  delay = true;
  a.tenantId.value = "B";
  await flush();
  a.tenantId.value = "A";
  await flush();
  delayed.resolve(ok([{ processName: "stale" }]));
  await flush();
  function form(tab, tenant, amount) {
    assert.equal(tab.applicants.value[1].account, tenant);
    assert.equal(tab.processes.value[0].processName, tenant);
    const instance = { checkValidity: () => true, submission: { data: { amount } } };
    const result = ref(null);
    const { submit } = useRuntimeSubmit({
      ...tab, idempotencyKey: ref("key-" + tenant), processDefId: ref("shared"), processVersionNo: ref(1),
      selectedForm: ref({ formId: "same", formVersionNo: 1 }), uploadSessionId: ref(""),
      uploadBatchExpiresDate: ref(""), attachmentFiles: ref({}), attachmentFields: ref([]),
      pendingDeletes: ref(0), refreshAttachmentFields() {}, canSubmitDataActions: () => true,
      result, formDirty: ref(true), getFormInstance: () => instance, getScriptRunner: () => null,
    });
    return { submit, result };
  }
  const first = form(a, "A", 100);
  const second = form(b, "B", 200);
  await Promise.all([second.submit(), first.submit()]);
  assert.deepEqual(submissions, [["B", "user", 200, "key-B"], ["A", "user", 100, "key-A"]]);
  assert.equal(first.result.value.documentNumber, "A");
  assert.equal(second.result.value.documentNumber, "B");
});

test("workspace ignores a late batch of tasks, requests and notifications", async () => {
  const gate = Promise.withResolvers();
  const workspace = await load("pages/workspace.vue", async (url, { headers }) => {
    const tenant = headers["X-FlowMint-Tenant"];
    if (tenant === "A") await gate.promise;
    if (url.includes("notifications")) return ok({ notifications: [tenant], unreadCount: 1 });
    return ok([tenant]);
  }, "tenantId,inbox,myRequests,notifications,loading");
  workspace.tenantId.value = "A";
  await nextTick();
  workspace.tenantId.value = "B";
  await flush();
  gate.resolve();
  await flush();
  for (const list of [workspace.inbox, workspace.myRequests, workspace.notifications]) {
    assert.equal(list.value[0], "B");
  }
  assert.equal(workspace.loading.value, false);
});

test("changing only the tenant creates a fresh page for identical business IDs", async () => {
  for (const path of ["requests/start/index", "requests/start/[processDefId]", "tasks/[id]",
    "requests/[id]", "fm_prog007d0004/index"]) {
    const source = await readFile(new URL("../pages/" + path + ".vue", import.meta.url), "utf8");
    const meta = source.match(/definePageMeta\(([\s\S]*?)\);/)[1];
    const { key } = vm.runInNewContext("(" + meta + ")");
    const route = tenant => ({ path, query: { tenant, applicant: "user" } });
    assert.notEqual(key(route("A")), key(route("B")), path);
    assert.equal(key(route("A")), key(route("A")), path);
  }
});
