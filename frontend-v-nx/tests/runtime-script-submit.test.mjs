import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import test from "node:test";
import vm from "node:vm";
import { transform } from "esbuild";
import { ref } from "vue";

const source = await readFile(new URL("../composables/useFormCustomJavascript.ts", import.meta.url), "utf8");
const { code } = await transform(source, { loader: "ts", format: "cjs" });

async function fixture(beforeSubmit = "return ctx.getValue(\"total\");") {
  const gate = Promise.withResolvers();
  const sandbox = {
    module: { exports: {} }, gate, setTimeout, clearTimeout,
    require: () => ({
      ref, toast: { error() {} }, getAxiosInstance: () => ({}),
      setFormDataPath: (data, key, value) => { data[key] = value; },
    }),
  };
  vm.runInNewContext(code, sandbox);
  let change;
  const form = {
    submission: { data: { amount: 5, total: 10 } },
    on: (_, handler) => { change = handler; },
  };
  const script = await sandbox.module.exports.useFormCustomJavascript().attach({
    form, mode: "RUNTIME_START", hookTimeoutMs: 1000,
    scriptContent: `return {
      async onFieldChange(ctx) {
        const amount = ctx.getValue("amount");
        if (amount < 0) throw Error("invalid");
        await gate.promise;
        await ctx.setValue("total", amount * 2);
      },
      async beforeSubmit(ctx) { ${beforeSubmit} }
    }`,
  });
  return {
    form, gate, script,
    edit(amount) {
      form.submission.data.amount = amount;
      return change({ data: form.submission.data });
    },
  };
}

test("beforeSubmit redraw updates controls without queuing a Form.io change", async () => {
  const { form, script } = await fixture("await ctx.redraw(); return ctx.getValue('total');");
  form.setSubmission = () => { form.changing = true; };
  let refreshed = false;
  form.setValue = (submission, flags) => {
    assert.equal(submission.data.total, 10);
    assert.equal(flags.noUpdateEvent, true);
    refreshed = true;
  };
  assert.equal(await script.run("beforeSubmit"), 10);
  assert.equal(refreshed, true);
});

test("a real edit during beforeSubmit still blocks submission", async () => {
  const { gate, script, edit } = await fixture("await gate.promise;");
  const submit = script.run("beforeSubmit");
  await new Promise(resolve => setImmediate(resolve));
  const change = edit(7);
  gate.resolve();
  await change;
  await assert.rejects(submit, /檢核期間欄位已變更/);
});

test("submit waits for the last queued calculation", async () => {
  const { gate, script, edit } = await fixture();
  const first = edit(12);
  const submit = script.run("beforeSubmit");
  await edit(14);
  gate.resolve();
  await first;
  assert.equal(await submit, 28);
});

test("submit waits for Form.io to emit its debounced change", async () => {
  const { form, gate, script, edit } = await fixture();
  form.changing = true;
  const submit = script.run("beforeSubmit");
  form.changing = false;
  gate.resolve();
  await edit(12);
  assert.equal(await submit, 24);
});

test("failed changes block submission until a successful edit", async () => {
  const { gate, script, edit } = await fixture();
  await edit(-1);
  await assert.rejects(script.run("beforeSubmit"), /欄位連動失敗/);
  gate.resolve();
  await edit(9);
  assert.equal(await script.run("beforeSubmit"), 18);
});

test("unloading cancels submission during calculation", async () => {
  const { gate, script, edit } = await fixture();
  const change = edit(12);
  const submit = script.run("beforeSubmit");
  await script.detach();
  gate.resolve();
  await change;
  await assert.rejects(submit, /已卸載/);
});

test("timeout prevents submission and late writes", async () => {
  const { form, gate, script, edit } = await fixture();
  const change = edit(12);
  await assert.rejects(script.run("beforeSubmit"), /欄位連動/);
  await change;
  gate.resolve();
  await new Promise(resolve => setImmediate(resolve));
  assert.equal(form.submission.data.total, 10);
});
