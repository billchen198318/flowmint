import assert from "node:assert/strict";
import test from "node:test";
import { attachmentLocations, hydrateAttachmentFields, serializeAttachmentFields, useRuntimeAttachments } from "../composables/useRuntimeAttachments.ts";

for (const type of ["datagrid", "editgrid"]) {
  test(type + " nested attachment follows its row after deletion and reload", () => {
    const schema = { components: [{ type: "container", key: "box", components: [
      { type, key: "items", components: [{ type: "file", key: "proof" }] },
    ] }] };
    const data = { box: { items: [
      { note: "first", proof: ["a"] }, { note: "second", proof: ["b"] },
    ] } };
    const files = ["a", "b"].map(attachmentId => ({ fieldKey: "proof", attachmentId }));
    const runtime = useRuntimeAttachments({ getFormInstance: () => ({ submission: { data } }) });
    runtime.prepareAttachmentFields(schema);
    runtime.refreshAttachmentFields();
    files.forEach((file, index) => {
      runtime.attachmentFiles.value[`box.items.${index}.proof`] = [file];
    });
    data.box.items.shift();
    runtime.refreshAttachmentFields();
    assert.deepEqual(runtime.attachmentFiles.value["box.items.0.proof"], [files[1]]);
    // No delete request was sent, so the removed row's upload still needs cleanup.
    assert.deepEqual(runtime.attachmentFiles.value["orphan:a"], [files[0]]);
    const saved = JSON.parse(JSON.stringify(data));
    const result = hydrateAttachmentFields(saved, schema.components, files);
    assert.equal(result.box.items.length, 1);
    assert.equal(result.box.items[0].note, "second");
    assert.deepEqual(result.box.items[0].proof.map(file => file.url), ["#flowmint-attachment-b"]);
    assert.deepEqual(saved.box.items[0].proof, ["b"]);
  });
}

test("request details preserve textarea values and hydrate only referenced table files", () => {
  const data = { purpose: "test", files: ["a"] };
  const result = hydrateAttachmentFields(data, [
    { type: "textarea", key: "purpose", rows: 3 },
    { type: "table", rows: [[{ components: [{ type: "file", key: "files" }] }]] },
  ], [
    { fieldKey: "files", attachmentId: "a", fileName: "a.pdf" },
    { fieldKey: "files", attachmentId: "b", fileName: "b.pdf" },
  ]);
  assert.equal(result.purpose, "test");
  assert.deepEqual(result.files.map(file => file.url), ["#flowmint-attachment-a"]);
  assert.deepEqual(data.files, ["a"]);
});

test("request detail grid rows keep separate attachment references", () => {
  const result = hydrateAttachmentFields({ items: [{ proof: "a" }, { proof: "b" }] }, [
    { type: "datagrid", key: "items", components: [
      { type: "textarea", key: "note", rows: 2 },
      { type: "file", key: "proof" },
    ] },
  ], ["a", "b"].map(attachmentId => ({ fieldKey: "proof", attachmentId })));
  assert.deepEqual(result.items.map(row => row.proof[0].url),
    ["#flowmint-attachment-a", "#flowmint-attachment-b"]);
});

test("textarea height does not create attachment fields", () => {
  const runtime = useRuntimeAttachments({});
  runtime.prepareAttachmentFields({
    components: [{ type: "textarea", key: "requestReason", rows: 3 }],
  });
  assert.equal(runtime.hasAttachmentFields(), false);
  assert.deepEqual(runtime.attachmentFields.value, []);
});

test("table attachments keep their container path alongside textareas", () => {
  const runtime = useRuntimeAttachments({});
  const file = { type: "file", key: "proof" };
  runtime.prepareAttachmentFields({
    components: [{ type: "container", key: "card", components: [
      { type: "textarea", key: "officeAddressZh", rows: 2 },
      { type: "table", rows: [[{ components: [file] }]] },
    ] }],
  });
  assert.equal(runtime.hasAttachmentFields(), true);
  assert.equal(file.hidden, true);
  assert.deepEqual(runtime.attachmentFields.value.map(f => f.stateKey), ["card.proof"]);
});

for (const type of ["datagrid", "editgrid"]) {
  test(type + " task approval preserves row ownership and stored file order", () => {
    const schema = [
      { type: "file", key: "cover" },
      { type: "container", key: "box", components: [
        { type, key: "items", components: [{ type: "file", key: "proof" }] },
      ] },
    ];
    const data = { cover: ["d", "c"], box: { items: [
      { proof: ["b", "a"] }, { proof: ["e"] }, { proof: [] }, { note: "no files" },
    ] } };
    const files = ["a", "b", "c", "d", "e", "extra"].map(attachmentId => ({
      attachmentId, fileName: "same.png", fieldKey: ["c", "d"].includes(attachmentId) ? "cover" : "proof",
    }));
    const form = hydrateAttachmentFields(data, schema, files);
    assert.equal(form.box.items[0].proof[0].url, "#flowmint-attachment-b");
    assert.equal(form.box.items[1].proof[0].url, "#flowmint-attachment-e");
    assert.equal(attachmentLocations(data, schema).get("e"), "box / items / 第 2 列 / proof");
    assert.deepEqual(serializeAttachmentFields(form, schema), data);
    assert.equal(form.box.items[0].proof[0].name, "same.png");
    assert.deepEqual(serializeAttachmentFields(data, schema), data);
  });
}
