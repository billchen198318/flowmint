import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import test from "node:test";
import { parse } from "@vue/compiler-sfc";
import { compile, createSSRApp } from "vue";
import { renderToString } from "vue/server-renderer";

for (const [page, list] of [
  ["fm_prog007d0004/index", "items"],
  ["operations/processes", "processes"],
]) {
  test(page + " shows the owner and identifies the proxy initiator", async () => {
    const source = await readFile(new URL("../pages/" + page + ".vue", import.meta.url), "utf8");
    const template = parse(source).descriptor.template.content;
    const body = template.match(/<tbody>[^]*?<\/tbody>/)?.[0];
    assert.ok(body);
    const app = createSSRApp({
      render: compile("<table>" + body + "</table>"),
      components: { NuxtLink: { render: () => null } },
      setup: () => ({
        [list]: [{ processInstanceId: "id", ownerAccount: "alice", initiatorAccount: "bob" }],
        loading: false, detailLoading: false, tenantId: "A01", statusClass: {}, statusLabel: {},
        formatDate: () => "", formatDuration: () => "", loadDetail() {},
      }),
    });
    const html = await renderToString(app);
    assert.match(html, /<td>alice<[^>]+>發起：bob</);
  });
}
