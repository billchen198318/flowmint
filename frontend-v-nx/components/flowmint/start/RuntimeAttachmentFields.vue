<script setup lang="ts">
defineProps<{
  fields: any[];
  files: Record<string, any[]>;
  uploadSessionId: string;
  uploadingField: string;
  disabled: boolean;
  acceptedFileTypes: (field: any) => string;
}>();

defineEmits<{
  upload: [field: any, event: Event];
  delete: [field: any, attachment: any];
}>();
</script>

<template>
  <div v-if="fields.length" class="attachments mt-4">
    <div v-for="field in fields" :key="field.stateKey" class="attachment-field">
      <label class="form-label fw-semibold">
        {{ field.label || field.key }}
        <span v-for="(part, index) in field.path" :key="index">
          <template v-if="typeof part === 'number'">（第 {{ part + 1 }} 列）</template>
        </span>
        <span v-if="field.validate?.required" class="text-danger">*</span>
      </label>
      <input v-if="!field.orphaned"
        class="form-control"
        type="file"
        :accept="acceptedFileTypes(field)"
        :disabled="!uploadSessionId || !!uploadingField || disabled"
        @change="$emit('upload', field, $event)"
      >
      <div v-if="!field.orphaned" class="form-text">
        單檔上限 {{ field.fileMaxSize || "8MB" }}；最多
        {{ field.multiple ? field.maxNumberOfFiles || 10 : 1 }} 個。
        <span v-if="field.path.some((part: unknown) => typeof part === 'number')">
          件數與容量限制按列計算，同欄所有列合計最多 20 件、50 MB。
        </span>
      </div>
      <ul v-if="files[field.stateKey]?.length" class="list-group mt-2">
        <li
          v-for="file in files[field.stateKey]"
          :key="file.attachmentId"
          class="list-group-item d-flex justify-content-between align-items-center"
        >
          <span>{{ file.fileName }}</span>
          <button
            type="button"
            class="btn btn-sm btn-outline-danger"
            :disabled="disabled || !!uploadingField"
            @click="$emit('delete', field, file)"
          >
            刪除
          </button>
        </li>
      </ul>
    </div>
  </div>
</template>

<style scoped>
.attachment-field {
  margin-bottom: 1rem;
  padding: 1rem;
  border: 1px solid #e1e7ef;
  border-radius: .8rem;
}
</style>
