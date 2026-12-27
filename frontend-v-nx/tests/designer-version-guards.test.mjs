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

async function fixture(page, post = assert.fail) {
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
  const state = sandbox.module.exports.default.setup({ edit: true }, { expose: noop });
  return { state, warnings, prompts };
}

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
