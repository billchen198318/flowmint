import assert from "node:assert/strict";
import test from "node:test";
import { hydrateAttachmentFields, useRuntimeAttachments } from "../composables/useRuntimeAttachments.ts";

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
