import assert from "node:assert/strict";
import test from "node:test";
import { useRuntimeAttachments } from "../composables/useRuntimeAttachments.ts";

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
