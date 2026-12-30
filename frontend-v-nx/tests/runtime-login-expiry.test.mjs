import assert from "node:assert/strict";
import test from "node:test";
import { readFile } from "node:fs/promises";
import vm from "node:vm";
import axios from "axios";
import { transform } from "esbuild";

const read = path => readFile(new URL("../" + path, import.meta.url), "utf8");

async function fixture(refreshOk = false) {
  const calls = [], redirects = [], alerts = [];
  const client = axios.create();
  const deps = {
    useBaseStore: () => ({}),
    useRuntimeConfig: () => ({ public: { apiUrl: "", ckHeadName: "fm" } }),
  };
  const request = async url => {
    calls.push(url);
    if (calls.length > 5) throw Error("unexpected retry");
    if (url === "/auth/logout" || (refreshOk && calls.length > 1)) {
      return { data: { username: "user" }, headers: {} };
    }
    throw Object.assign(Error("expired"), {
      config: { url }, response: { status: 401, data: { username: null }, headers: {} },
    });
  };
  client.defaults.adapter = config => request(config.url);
  const sandbox = {
    ...deps, $fetch: request, useCookie: () => ({ value: "Y" }),
    localStorage: { removeItem() {} }, alert: message => alerts.push(message),
    window: { location: { pathname: "/requests/start/test", replace: url => redirects.push(url) } },
    require: name => name === "axios" ? client : deps,
  };
  for (const path of ["components/BaseHelper.ts", "composables/useApi.ts"]) {
    const module = { exports: {} };
    const { code } = await transform(await read(path), { loader: "ts", format: "cjs" });
    vm.runInNewContext(code, { ...sandbox, module });
    Object.assign(deps, module.exports);
  }
  const page = await read("pages/requests/start/[processDefId].vue");
  const guard = page.slice(page.indexOf("const beforeUnload"), page.indexOf("const loadStart"));
  const { code } = await transform(guard, { loader: "ts" });
  const beforeUnload = vm.runInNewContext(code + "\nbeforeUnload", {
    ...deps, hasUnsavedChanges: { value: true },
  });
  const warns = () => {
    let prevented = false;
    beforeUnload({ preventDefault() { prevented = true; } });
    return prevented;
  };
  return { calls, redirects, alerts, warns, ...deps };
}

for (const url of ["/fm/requests/submit", "/fm/attachments/sessions/files", "/fm/data-actions/test/execute"]) {
  const send = f => url.includes("data-actions")
    ? f.getAxiosInstance().post(url, {}) : f.useApi(url, { method: "POST" });

  test(url + " failed refresh forces login without replay or discard prompt", async () => {
    const f = await fixture();
    assert.equal(f.warns(), true);
    await assert.rejects(send(f), /expired/);
    assert.deepEqual(f.calls, [url, "/auth/refreshNewToken", "/auth/logout"]);
    assert.deepEqual(f.redirects, ["/login"]);
    assert.equal(f.alerts.length, 1);
    assert.equal(f.warns(), false);
  });

  test(url + " successful refresh retries once and retains discard prompt", async () => {
    const f = await fixture(true);
    await send(f);
    assert.deepEqual(f.calls, [url, "/auth/refreshNewToken", url]);
    assert.deepEqual(f.redirects, []);
    assert.equal(f.warns(), true);
  });
}
