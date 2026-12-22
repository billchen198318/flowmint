import assert from "node:assert/strict";
import test from "node:test";
import { applyTaskFieldPolicy } from "../composables/useTaskFieldPolicy.ts";

const apply = (components, fields) => applyTaskFieldPolicy(
  { components }, JSON.stringify({ default: "READ", fields }),
);

test("proof panel permits the three editable fields without unlocking siblings", () => {
  const panel = { type: "panel", key: "proofPanel", components: [
    { type: "select", key: "proofDecision" },
    { type: "checkbox", key: "finalProofConfirmed" },
    { type: "textarea", key: "proofComment", rows: 2 },
    { type: "file", key: "proofAttachments" },
  ] };
  apply([panel], { proofDecision: "EDIT", finalProofConfirmed: "EDIT", proofComment: "EDIT" });
  assert.equal(panel.disabled, false);
  assert.deepEqual(panel.components.map(c => c.disabled), [false, false, false, true]);
  apply([panel], {});
  assert.equal(panel.disabled, true);
  assert.ok(panel.components.every(c => c.disabled));
});

test("explicit parent restrictions take precedence over child edits", () => {
  for (const access of ["READ", "NONE", "HIDDEN"]) {
    const panel = { type: "panel", key: "panel", components: [{ type: "textfield", key: "note" }] };
    apply([panel], { panel: access, note: "EDIT" });
    assert.equal(panel.disabled, true);
    assert.equal(panel.hidden, access !== "READ");
  }
});

test("nested layout traversal applies policy to every column and table cell", () => {
  const field = key => ({ type: "textfield", key });
  const a = field("a"), b = field("b"), c = field("c");
  const table = { type: "table", key: "t", rows: [[{ components: [b] }, { components: [c] }]] };
  const columns = { type: "columns", key: "cols", columns: [
    { components: [a] }, { components: [table] },
  ] };
  apply([columns], { a: "EDIT", b: "EDIT", c: "HIDDEN" });
  assert.ok([columns, table, a, b].every(item => item.disabled === false));
  assert.equal(c.hidden, true);
});

test("a read-only data grid stays locked even when inside an editable panel", () => {
  const grid = { type: "datagrid", key: "items", components: [{ type: "textfield", key: "price" }] };
  apply([{ type: "panel", key: "panel", components: [grid, { type: "textfield", key: "note" }] }],
    { note: "EDIT", items: "READ", "items[].price": "EDIT" });
  assert.equal(grid.disabled, true);
});
