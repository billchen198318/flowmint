import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import test from "node:test";
import vm from "node:vm";
import { transform } from "esbuild";

async function load(name, dependencies) {
  const source = await readFile(new URL("../composables/" + name + ".ts", import.meta.url), "utf8");
  const { code } = await transform(source, {
    loader: "ts", format: "cjs",
    define: { "import.meta.env": JSON.stringify({ VITE_SUCCESS_FLAG: "Y", VITE_API_URL: "" }) },
  });
  const module = { exports: {} };
  vm.runInNewContext(code, { module, Error, require: () => dependencies });
  return module.exports;
}

test("missing response field reports one error and allows a successful retry", async () => {
  const events = [];
  let response = { name: "new" };
  const actions = await load("useFormDataAction", {
    getAxiosInstance: () => ({
      post: async () => ({ data: { success: "Y", value: { data: response } } }),
    }),
  });
  const bridge = await load("useFormioDataActionBridge", {
    ...actions, escapeQifuHtmlMsg: text => text,
    toast: { error: () => events.push("error"), success: () => events.push("success"),
      warning: () => events.push("warning") },
  });
  let lookup;
  const data = { unitPrice: 100, name: "old" };
  const form = { submission: { data }, on: (_, handler) => { lookup = handler; } };
  bridge.useFormioDataActionBridge().attach(form, "A01", {
    dataActions: [{ event: "lookup", actionCode: "PRICE", statusTarget: "state",
      errorTarget: "error", responseMapping: { name: "name", unitPrice: "unitPrice" } }],
  }, async event => { events.push(event); });
  await lookup();
  assert.equal(data.state, "ERROR");
  assert.match(data.error, /回填失敗.*unitPrice/);
  assert.equal(data.name, "old");
  assert.equal(data.unitPrice, 100);
  assert.deepEqual(events, ["onDataActionError", "error"]);
  response = { name: "new", unitPrice: 0 };
  await lookup();
  assert.equal(data.state, "SUCCESS");
  assert.equal(data.error, "");
  assert.equal(data.name, "new");
  assert.equal(data.unitPrice, 0);
  assert.deepEqual(events, ["onDataActionError", "error", "onDataActionSuccess", "success"]);
});
