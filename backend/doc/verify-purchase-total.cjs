// node verify-purchase-total.cjs <exported FM_PURCHASE_REQUEST v1 CUSTOM_SCRIPT_CONTENT file>
const assert = require("node:assert/strict");
const fs = require("node:fs");
const vm = require("node:vm");
const test = require("node:test");
const source = fs.readFileSync(process.argv[2], "utf8");

async function form(initial, mode = "RUNTIME_START") {
  const api = vm.runInNewContext("(function(){" + source + "})()", {}, { timeout: 500 });
  const data = {
    currency: "TWD", exchangeRate: 1, taxRate: 5, expenseType: "OPEX",
    projectTotalAmount: initial,
    items: [{ itemName: "QA", quantity: 3, unitPrice: 100, unit: "pcs" }],
  };
  const ctx = {
    data, mode, redraw: async () => {}, executeDataAction: async () => ({}),
    setSelectOptions: async () => {}, setValue: async (key, value) => { data[key] = value; },
  };
  await api.onFormLoad(ctx);
  return async (key, value, total, project) => {
    if (key === "quantity") data.items[0].quantity = value;
    else data[key] = value;
    await api.onFieldChange({ ...ctx, changed: { component: { key } } });
    assert.deepEqual([data.totalAmountTwd, data.projectTotalAmount], [total, project]);
    const result = await api.beforeSubmit(ctx);
    if (project < total) assert.match(result.message, /專案總額不得低於/);
    else assert.equal(result, true);
    assert.equal(data.projectTotalAmount, project);
  };
}

test("automatic amounts follow rows, tax and currency", async () => {
  const change = await form();
  await change("quantity", 2, 210, 210);
  const first = { itemName: "A", quantity: 2, unitPrice: 100, unit: "pcs" };
  await change("items", [first, { ...first, quantity: 4, unitPrice: 50 }], 420, 420);
  await change("items", [first], 210, 210);
  await change("taxRate", 0, 200, 200);
  await change("currency", "USD", 200, 200);
  await change("exchangeRate", 32, 6400, 6400);
  await change("exchangeRate", 28, 5600, 5600);
});

test("manual amount survives equality and validation failure until reset", async () => {
  const change = await form();
  await change("projectTotalAmount", 630, 315, 630);
  await change("quantity", 6, 630, 630);
  await change("quantity", 7, 735, 630);
  await change("quantity", 2, 210, 630);
  await change("projectTotalAmount", 0, 210, 210);
  await change("quantity", 3, 315, 315);
});

test("prefilled amounts and correction tasks retain their totals", async () => {
  for (const mode of ["RUNTIME_START", "RUNTIME_TASK"]) {
    const change = await form(600, mode);
    await change("quantity", 7, 735, 600);
  }
});
