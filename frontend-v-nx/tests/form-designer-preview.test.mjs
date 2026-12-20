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

function fixture(defaults) {
  let preview;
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
        builder: () => ({ on: noop }),
        createForm: () => {
          preview = { submission: { data: { ...defaults } } };
          return preview;
        },
      },
    }),
  };
  vm.runInNewContext(code, sandbox);
  const state = sandbox.module.exports.default.setup({}, { expose: noop });
  state.designerHost.value = {};
  state.selectedVersion.value = { versionStatus: "DRAFT", schemaContent: "{}" };
  return {
    data: () => preview.submission.data,
    reset: state.resetPreview,
    async switchTo(mode) {
      state.setDesignerMode(mode);
      await setImmediate();
    },
  };
}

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
