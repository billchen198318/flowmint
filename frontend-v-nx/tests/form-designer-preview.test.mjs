import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import test from "node:test";
import { setImmediate } from "node:timers/promises";
import vm from "node:vm";
import { compileScript, parse } from "@vue/compiler-sfc";
import { transform } from "esbuild";
import { defineComponent, nextTick, ref } from "vue";

const source = await readFile(
  new URL("../pages/fm_prog005d0001/components/FormDesigner.vue", import.meta.url),
  "utf8",
);
const script = compileScript(parse(source).descriptor, { id: "form-preview-test" });
const { code } = await transform(script.content, {
  loader: "ts",
  format: "cjs",
  supported: { "dynamic-import": false },
});

function fixture(defaults, pending) {
  let preview;
  let builderOptions;
  const noop = () => {};
  const sandbox = {
    module: { exports: {} },
    require: () => ({
      defineComponent, ref, nextTick,
      onMounted: noop, onBeforeUnmount: noop,
      useRoute: noop, useRouter: noop, useSwalLoading: () => ({}),
      useFormCustomJavascript: () => ({ attach: () => ({}), clearConsole: noop }),
      useFormioDataActionBridge: () => ({ attach: noop }),
      toast: { error: assert.fail },
      Formio: {
        builder: (_, schema, options) => {
          builderOptions = options.builder;
          return { on: noop };
        },
        createForm: (_, schema) => {
          const amount = schema.components?.[0]?.defaultValue;
          if (pending && amount === 123) return pending.promise;
          preview = { submission: { data: amount == null ? { ...defaults } : { amount } } };
          return preview;
        },
      },
    }),
  };
  vm.runInNewContext(code, sandbox);
  const state = sandbox.module.exports.default.setup({}, { expose: noop });
  state.designerHost.value = {};
  state.selectedVersion.value = { oid: "draft", versionStatus: "DRAFT", schemaContent: "{}" };
  return {
    palette: () => builderOptions,
    serialize: (schema) => JSON.parse(state.serializeDesignerSchema(schema)),
    async select(oid, amount, versionStatus = "PUBLISHED") {
      state.selectVersion({
        oid, versionStatus,
        schemaContent: JSON.stringify({ components: [{ type: "number", key: "amount", defaultValue: amount }] }),
      });
      await setImmediate();
    },
    data: () => preview.submission.data,
    reset: state.resetPreview,
    async switchTo(mode) {
      state.setDesignerMode(mode);
      await setImmediate();
    },
  };
}

test("draft palette exposes File without enabling the premium group", async () => {
  const form = fixture({});
  await form.select("attachment-draft", 0, "DRAFT");
  assert.equal(form.palette().advanced.components.file, true);
  assert.equal(form.palette().premium, false);
});

test("only built-in Address conditions are stripped in either input mode", () => {
  const form = fixture({});
  const script = "show = _.get(instance, 'parent.manualMode', false);";
  const address = { type: "address", components: [
    { customConditional: script }, { customConditional: "show = true;" },
  ] };
  const saved = form.serialize({ components: [
    address, { ...address, enableManualMode: true }, { ...address, type: "panel" },
  ] });
  assert.equal(saved.components[0].components[0].customConditional, "");
  assert.equal(saved.components[0].components[1].customConditional, "show = true;");
  assert.equal(saved.components[1].components[0].customConditional, "");
  assert.equal(saved.components[2].components[0].customConditional, script);
  assert.equal(address.components[0].customConditional, script);
});

test("switching versions starts each preview with its own defaults", async () => {
  const form = fixture({ amount: 50 });
  await form.switchTo("preview");
  Object.assign(form.data(), { amount: 777, note: "draft only" });
  await form.select("published", 123);
  assert.equal(form.data().amount, 123);
  assert.equal(form.data().note, undefined);
  await form.select("retired", 0, "RETIRED");
  assert.equal(form.data().amount, 0);
  await form.select("draft", 50, "DRAFT");
  await form.switchTo("preview");
  assert.equal(form.data().amount, 50);
});

test("a late preview is destroyed when a newer version has opened", async () => {
  const pending = Promise.withResolvers();
  const form = fixture({}, pending);
  await form.select("published", 123);
  await form.select("retired", 42, "RETIRED");
  let destroyed = false;
  pending.resolve({ submission: { data: { amount: 123 } }, destroy: () => { destroyed = true; } });
  await setImmediate();
  assert.equal(destroyed, true);
  assert.equal(form.data().amount, 42);
});

test("reset discards trial input and keeps Form.io defaults", async () => {
  const form = fixture({ amount: 50 });
  await form.switchTo("preview");
  Object.assign(form.data(), { amount: 777, note: "trial" });
  await form.reset();
  assert.equal(form.data().amount, 50);
  assert.equal(form.data().note, undefined);
});

test("normal design and preview switches preserve input until reset", async () => {
  const form = fixture({});
  await form.switchTo("preview");
  form.data().amount = 777;
  await form.switchTo("design");
  await form.switchTo("preview");
  assert.equal(form.data().amount, 777);
  await form.reset();
  await form.switchTo("design");
  await form.switchTo("preview");
  assert.equal(form.data().amount, undefined);
});
