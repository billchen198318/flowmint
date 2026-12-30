import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import test from "node:test";
import vm from "node:vm";
import { compileScript, parse } from "@vue/compiler-sfc";
import { transform } from "esbuild";
import * as vue from "vue";

const processPage = "fm_prog004d0001/components/ProcessDesignerForm.vue";
const formPage = "fm_prog005d0001/components/FormDesigner.vue";
const noop = () => {};
const draft = { oid: "d", versionStatus: "DRAFT", bpmnXml: "<xml/>" };
const published = { oid: "p", versionStatus: "PUBLISHED" };

async function fixture(page, post = assert.fail, props = { edit: true }) {
  const source = await readFile(new URL("../pages/" + page, import.meta.url), "utf8");
  const script = compileScript(parse(source).descriptor, { id: "version-test" });
  const { code } = await transform(script.content, {
    loader: "ts", format: "cjs",
    define: {
      "import.meta.env.VITE_API_URL": '"/api"',
      "import.meta.env.VITE_SUCCESS_FLAG": '"Y"',
    },
  });
  const warnings = [];
  const prompts = [];
  const sandbox = {
    module: { exports: {} },
    require: () => ({
      ...vue, onMounted: noop, onBeforeUnmount: noop, escapeQifuHtmlMsg: String,
      useRoute: noop, useRouter: noop, is: () => false,
      PageConstants: { eventNamespace: "/test" },
      getAxiosInstance: () => ({ post }),
      useSwalLoading: () => ({
        showLoading: noop, hideLoading: noop,
        confirmFire: (_, accept) => prompts.push(accept),
      }),
      useFormCustomJavascript: () => ({ attach: noop, clearConsole: noop }),
      useFormioDataActionBridge: () => ({ attach: noop }),
      toast: { warning: message => warnings.push(message), error: assert.fail, success: noop },
    }),
  };
  vm.runInNewContext(code, sandbox);
  const state = sandbox.module.exports.default.setup(props, { expose: noop, emit: noop });
  return { state, warnings, prompts };
}

const actionPage = "fm_prog006d0002/components/DataActionForm.vue";
const action = {
  actionId: "query", tenantId: "A01", draftVersionNo: 1, lockVersion: 0,
  steps: [{ sqlContent: "SELECT 100" }],
};

test("Data Action Preview rejects unsaved SQL and clears results on input changes", async () => {
  let calls = 0;
  const { state, warnings } = await fixture(actionPage, async (path, body) => {
    if (path.endsWith("/pool-options")) return { data: { value: [] } };
    calls++;
    assert.equal(path, "/api/test/query/versions/1/preview");
    assert.equal(body.lockVersion, 0);
    assert.equal(body.commit, false);
    return { data: { success: "Y", value: 100 } };
  });
  state.apply(action);
  await vue.nextTick();
  await state.preview();
  assert.equal(state.previewResult.value, 100);
  state.form.value.steps[0].sqlContent = "SELECT 200";
  await vue.nextTick();
  assert.equal(state.previewResult.value, null);
  await state.preview();
  assert.match(warnings.at(-1), /尚未儲存/);
  assert.equal(state.form.value.steps[0].sqlContent, "SELECT 200");
  assert.equal(calls, 1);
});

test("Data Action Preview ignores late responses and clears old results on failure", async () => {
  let resolve;
  const { state } = await fixture(actionPage, async path => {
    if (path.endsWith("/pool-options")) return { data: { value: [] } };
    return new Promise(done => { resolve = done; });
  });
  state.apply(action);
  await vue.nextTick();
  const pending = state.preview();
  state.previewRequest.value = '{"value":2}';
  await vue.nextTick();
  resolve({ data: { success: "Y", value: 100 } });
  await pending;
  assert.equal(state.previewResult.value, null);
  const retry = state.preview();
  resolve({ data: { success: "Y", value: 200 } });
  await retry;
  assert.equal(state.previewResult.value, 200);
  const stale = state.preview();
  resolve({ data: { success: "E", message: "stale" } });
  await stale;
  assert.equal(state.previewResult.value, null);
});

for (const [page, fields] of [
  [formPage, ["formName", "description"]],
  [processPage, ["processName", "category", "processSortOrder", "description"]],
]) {
  test(page + " blocks publication until master changes are saved", async () => {
    const { state, warnings, prompts } = await fixture(page);
    await state.apply({ ...Object.fromEntries(fields.map(key => [key, ""])), versions: [{ ...draft }] });
    for (const field of fields) {
      state.form.value[field] = "edited";
      state.confirmPublish();
      assert.match(warnings.pop(), /未儲存/);
      assert.equal(prompts.length, 0);
      state.form.value[field] = "";
    }
    state.form.value.description = "saved";
    await state.apply({ ...state.form.value });
    state.confirmPublish();
    assert.equal(prompts.length, 1);
  });
}

for (const page of [formPage, processPage]) {
  for (const edited of [false, true]) {
    test(page + " retains conflicting draft with master edited=" + edited, async () => {
      const writes = [];
      const { state, warnings } = await fixture(page, async (url, body) => {
        if (url.endsWith("/update") || url.endsWith("/save-draft")) {
          writes.push({ url, body });
          return { data: { success: "N", message: "conflict" } };
        }
        return { data: { success: "Y", value: [] } };
      });
      await state.apply({
        oid: "master", tenantId: "A01", category: "QA", processKey: "QA", processName: "QA",
        formCode: "QA", formName: "QA", description: "initial",
        versions: [{ ...draft, schemaContent: "{}", contentSha256: "old", lockVersion: 1 }],
      });
      state.form.value.category = "QA";
      if (edited) state.form.value.description = "B edit";
      if (page === processPage) {
        state.modeler = {
          get: () => ({ filter: () => [], getAll: () => [] }),
          saveXML: () => ({ xml: "<B/>" }),
        };
      } else {
        state.selectedVersion.value.customScriptContent = "B";
      }
      await state.save();
      assert.deepEqual(writes.map(write => write.url), ["/api/test/version/save-draft"]);
      const { master } = writes[0].body;
      if (edited) {
        assert.equal(master.expectedMaster.description, "initial");
        assert.equal(master.description, "B edit");
      } else {
        assert.equal(master, undefined);
      }
      assert.equal(warnings.pop(), "conflict");
      assert.equal(state.form.value.description, edited ? "B edit" : "initial");
      assert.equal(state.selectedVersion.value.oid, draft.oid);
    });
  }
}

test("Groovy-only changes prompt before switching with unchanged XML", async () => {
  const { state, prompts } = await fixture(processPage);
  const node = { id: "n", businessObject: {
    $type: "bpmn:ServiceTask", taskType: "GROOVY", bindingId: "b",
  } };
  const registry = { get: () => node, filter: fn => [node].filter(fn) };
  state.modeler = {
    get: key => key === "elementRegistry" ? registry : { zoom: noop, _update: noop },
    importXML: noop, saveXML: () => ({ xml: draft.bpmnXml }),
  };
  await state.openVersion({ ...draft, groovyBindings: [
    { nodeId: "n", bindingId: "b", script: "original" },
  ] });
  node.businessObject.$groovyBinding.script = "edited";
  await state.requestOpenVersion(published);
  assert.equal(state.selectedVersion.value.oid, "d");
  assert.equal(node.businessObject.$groovyBinding.script, "edited");
  assert.equal(prompts.length, 1);
  // Cancelling leaves the draft open. Reverting the edit removes the prompt.
  prompts.pop();
  node.businessObject.$groovyBinding.script = "original";
  await state.requestOpenVersion(published);
  assert.equal(prompts.length, 0);
  assert.equal(state.selectedVersion.value.oid, "p");
});

test("switch clears candidates and ignores late preview responses", async () => {
  const pending = Promise.withResolvers();
  const { state } = await fixture(processPage, () => pending.promise);
  await state.openVersion(published);
  state.previewAccount.value = "tester";
  const request = state.previewResolvers();
  state.resolverPreview.value = ["old"];
  await state.openVersion(draft);
  assert.equal(state.resolverPreview.value.length, 0);
  pending.resolve({ data: { success: "Y", value: ["late"] } });
  await request;
  assert.equal(state.resolverPreview.value.length, 0);
});

for (const page of ["fm_prog005d0001/components/FormDataActionBindingEditor.vue",
  "fm_prog004d0001/components/DataActionTaskPanel.vue"]) {
  test(page + " ignores options and metadata from the previous tenant", async () => {
    const pending = Promise.withResolvers();
    const props = vue.reactive({
      tenantId: "A", element: { id: "node", businessObject: { actionCode: "POST" } },
      modeler: { get: () => ({ updateProperties: (el, values) => Object.assign(el.businessObject, values) }) },
    });
    const urls = [];
    const { state } = await fixture(page, async (url, _, config) => {
      const tenant = config.headers["X-FlowMint-Tenant"];
      urls.push(tenant + url);
      if (tenant === "A") await pending.promise;
      const value = url.endsWith("/options") ? [{ value: "POST", label: tenant }]
        : { actionName: tenant, versionNo: tenant === "A" ? 1 : 2 };
      return { data: { success: "Y", value } };
    }, props);
    if (state.selectAction) {
      state.actionCode.value = "POST";
      void state.selectAction();
    }
    props.tenantId = "B";
    await vue.nextTick();
    if (state.selectAction) {
      assert.equal(state.actionCode.value, "");
      state.actionCode.value = "POST";
      await state.selectAction();
    }
    pending.resolve();
    await new Promise(resolve => setImmediate(resolve));
    assert.equal(state.actionOptions.value[0].label, "B");
    assert.equal(state.metadata.value.actionName, "B");
    assert.ok(urls.includes("B/api/fm/data-actions/POST/metadata"));
    if (!state.selectAction) assert.equal(props.element.businessObject.actionVersion, 2);
  });
}

test("pool options ignore a late response for another tenant", async () => {
  const pending = Promise.withResolvers();
  const { state } = await fixture(actionPage, async (_, body) => {
    if (body.tenantId === "A") await pending.promise;
    return { data: { success: "Y", value: [{ label: body.tenantId }] } };
  }, { edit: false });
  state.form.value.tenantId = "A";
  await vue.nextTick();
  state.form.value.tenantId = "B";
  await vue.nextTick();
  pending.resolve();
  await new Promise(resolve => setImmediate(resolve));
  assert.equal(state.pools.value[0].label, "B");
  state.form.value.tenantId = "";
  await vue.nextTick();
  assert.equal(state.pools.value.length, 0);
});
