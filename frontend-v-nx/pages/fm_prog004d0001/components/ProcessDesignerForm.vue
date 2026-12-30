<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, shallowRef, triggerRef, watch } from "vue";
import { useRoute, useRouter } from "vue-router";
import BpmnModeler from "bpmn-js/lib/Modeler";
import { is } from "bpmn-js/lib/util/ModelUtil";
import "bpmn-js/dist/assets/diagram-js.css";
import "bpmn-js/dist/assets/bpmn-font/css/bpmn.css";
import { toast } from "vue3-toastify";
import "vue3-toastify/dist/index.css";
import Toolbar from "@/components/Toolbar.vue";
import ApprovalAuthorityPanel from "./ApprovalAuthorityPanel.vue";
import SequenceFlowConditionPanel from "./SequenceFlowConditionPanel.vue";
import DataActionTaskPanel from "./DataActionTaskPanel.vue";
import GroovyTaskPanel from "./GroovyTaskPanel.vue";
import type { GroovyBinding } from "../bpmn/groovyContract";
import {
  previewBindings,
  type PrepareGroovyPreview,
} from "../bpmn/groovyPreview";
import {
  MAX_PROCESS_BUNDLE_BYTES,
  createProcessVersionBundle,
  parseProcessVersionBundle,
  missingFormMessage,
  serializeProcessVersionBundle,
  stageProcessBundleModeler,
  validateProcessBundleDiagram,
  type ProcessVersionBundle,
} from "../bpmn/processVersionBundle";
import BpmnDesignerHelp from "./BpmnDesignerHelp.vue";
import flowmintBpmnModule from "../bpmn/FlowmintPaletteProvider";
import flowmintModdle from "../bpmn/flowmint-moddle.json";
import {
  checkInvalid,
  escapeQifuHtmlMsg,
  getAxiosInstance,
  invalidFeedback,
} from "@/components/BaseHelper";
import { useSwalLoading } from "@/composables/useSwalLoading";
import { PageConstants } from "../config";

const props = defineProps<{ edit?: boolean }>();
const route = useRoute();
const router = useRouter();
const { showLoading, hideLoading, confirmFire } = useSwalLoading();
const tenants = ref<any[]>([]);
const processCategories = ref<any[]>([]);
const categoryRows = ref<any[]>([]);
const newCategory = () => ({
  oid: "",
  tenantId: form.value?.tenantId || "",
  categoryCode: "",
  categoryLabel: "",
  iconCode: "grid",
  sortOrder: 0,
  status: "ACTIVE",
});
const categoryEditor = ref<any>({});
const checkFields = ref<Record<string, string>>({});
const canvas = ref<HTMLElement | null>(null);
const selectedVersion = ref<any>(null);
const bundleFileInput = ref<HTMLInputElement | null>(null);
const bundleBusy = ref(false);
const importedBundlePending = ref(false);
const publishedForms = ref<any[]>([]);
const selectedElement = shallowRef<any>(null);
const selectedTask = shallowRef<any>(null);
const selectedSystemTask = shallowRef<any>(null);
const selectedFlow = shallowRef<any>(null);
const designerHelp = ref<InstanceType<typeof BpmnDesignerHelp> | null>(null);
const openSelectedHelp = () => {
  const type = selectedElement.value?.businessObject?.$type;
  const topic =
    type === "bpmn:UserTask"
      ? "user-task"
      : type === "bpmn:ServiceTask"
        ? selectedElement.value?.businessObject?.taskType === "GROOVY"
          ? "groovy-editor"
          : "service-task"
        : type === "bpmn:SequenceFlow"
          ? "conditions"
          : type?.endsWith("Gateway")
            ? "gateways"
            : ["bpmn:StartEvent", "bpmn:EndEvent"].includes(type)
              ? "events"
              : "quick-start";
  designerHelp.value?.open(topic);
};
const publishError = ref("");
const previewAccount = ref("");
const previewFormData = ref("{}");
const resolverPreview = ref<any[]>([]);
let previewGeneration = 0;
const clearResolverPreview = () => {
  previewGeneration++;
  resolverPreview.value = [];
};
watch([previewAccount, previewFormData], clearResolverPreview, { flush: "sync" });
const resolverAccounts = ref<any[]>([]);
const approvalGroups = ref<any[]>([]);
const approvalLevels = ref<any[]>([]);
const orgTitles = ref<any[]>([]);
const orgDuties = ref<any[]>([]);
const orgUnits = ref<any[]>([]);
const addStartPolicy = () => {
  if (selectedVersion.value?.versionStatus !== "DRAFT") return;
  selectedVersion.value.startPolicies ||= [];
  selectedVersion.value.startPolicies.push({
    policySeq: selectedVersion.value.startPolicies.length + 1,
    subjectType: "ALL",
    subjectRefId: "",
    allowStart: "Y",
  });
};
const removeStartPolicy = (index: number) => {
  if (selectedVersion.value?.versionStatus !== "DRAFT") return;
  selectedVersion.value.startPolicies.splice(index, 1);
  selectedVersion.value.startPolicies.forEach(
    (policy: any, policyIndex: number) => (policy.policySeq = policyIndex + 1),
  );
};
const startPolicyOptions = (subjectType: string) => {
  if (subjectType === "ACCOUNT") return resolverAccounts.value;
  if (subjectType === "APPROVAL_GROUP") return approvalGroups.value;
  if (subjectType === "ORG_UNIT") return orgUnits.value;
  return [];
};
const changeStartPolicyType = (policy: any) => {
  policy.subjectRefId = "";
};
let modeler: any = null;
const draftFields = [
  "bpmnXml",
  "taskForms",
  "taskPolicies",
  "assignmentRules",
  "startPolicies",
  "groovyBindings",
] as const;
let draftOpenBaseline: {
  oid: string;
  xml: string;
  scripts: string;
  settings: Record<string, any>;
} | null = null;
const draftSettings = (version: any) =>
  Object.fromEntries(
    draftFields.map((field) => [field, version?.[field] || []]),
  );
const cloneSettings = (settings: Record<string, any>) =>
  JSON.parse(JSON.stringify(settings));
const newForm = () => ({
  oid: "",
  tenantId: "",
  processKey: "",
  processName: "",
  category: "",
  processSortOrder: 0,
  status: "DRAFT",
  description: "",
  versions: [] as any[],
});
const form = ref<any>(newForm());
const post = (path: string, body: any = {}) =>
  getAxiosInstance().post(
    import.meta.env.VITE_API_URL + PageConstants.eventNamespace + path,
    body,
  );
const responseOk = (response: any) =>
  response.data?.success === import.meta.env.VITE_SUCCESS_FLAG;
const showResponse = (response: any) => {
  if (!responseOk(response)) {
    toast.warning(escapeQifuHtmlMsg(response.data?.message || "操作失敗"));
    return false;
  }
  toast.success(response.data.message);
  return true;
};
const selectedTaskRule = computed(() =>
  selectedVersion.value?.taskForms?.find(
    (item: any) => item.taskDefKey === selectedTask.value?.id,
  ),
);
const selectedTaskStartForm = computed({
  get: () => {
    try {
      return JSON.parse(selectedTaskRule.value?.fieldPolicy || "{}").startForm === true;
    } catch {
      return false;
    }
  },
  set: (enabled: boolean) => {
    const rule = selectedTaskRule.value;
    if (!rule) return;
    try {
      const policy = JSON.parse(rule.fieldPolicy || "{}");
      if (!policy || typeof policy !== "object" || Array.isArray(policy)) {
        throw new Error("invalid policy");
      }
      policy.startForm = enabled;
      rule.fieldPolicy = JSON.stringify(policy);
    } catch {
      toast.warning("請先修正欄位權限 JSON，再設定起單用表單");
    }
  },
});
const selectedTaskPolicy = computed(() =>
  selectedVersion.value?.taskPolicies?.find(
    (item: any) => item.taskDefKey === selectedTask.value?.id,
  ),
);
const adjustTaskReminder = () => {
  const policy = selectedTaskPolicy.value;
  if (!policy) return;
  const due = Number(policy.dueHours);
  const reminder = Number(policy.reminderBeforeHours);
  if (!Number.isInteger(due) || due <= 1 ||
      (policy.reminderBeforeHours != null &&
       (!Number.isInteger(reminder) || reminder < 1 || reminder >= due))) {
    policy.reminderBeforeHours = null;
  }
};
const selectedAssignmentRule = computed(() =>
  selectedVersion.value?.assignmentRules?.find(
    (item: any) =>
      item.taskDefKey === selectedTask.value?.id && item.ruleSeq === 1,
  ),
);
const ruleConfig = () => {
  try {
    return JSON.parse(selectedAssignmentRule.value?.resolverConfig || "{}");
  } catch {
    return {};
  }
};
const selectedFixedAccounts = computed({
  get: () => ruleConfig().accounts || [],
  set: (accounts: string[]) => {
    if (selectedAssignmentRule.value)
      selectedAssignmentRule.value.resolverConfig = JSON.stringify({
        accounts,
      });
  },
});
const selectedApprovalGroup = computed({
  get: () => ruleConfig().approvalGroupId || "",
  set: (approvalGroupId: string) => {
    if (selectedAssignmentRule.value)
      selectedAssignmentRule.value.resolverConfig = JSON.stringify({
        approvalGroupId,
      });
  },
});
const selectedApprovalLevel = computed({
  get: () => ruleConfig().approvalLevelId || "",
  set: (approvalLevelId: string) => {
    if (selectedAssignmentRule.value) {
      selectedAssignmentRule.value.resolverConfig = JSON.stringify({
        ...ruleConfig(),
        approvalLevelId,
      });
    }
  },
});
const selectedLevelMatchMode = computed({
  get: () => ruleConfig().levelMatchMode || "EXACT",
  set: (levelMatchMode: string) => {
    if (selectedAssignmentRule.value) {
      selectedAssignmentRule.value.resolverConfig = JSON.stringify({
        ...ruleConfig(),
        levelMatchMode,
      });
    }
  },
});
const selectedOrgTitle = computed({
  get: () => ruleConfig().titleId || "",
  set: (titleId: string) => {
    if (selectedAssignmentRule.value)
      selectedAssignmentRule.value.resolverConfig = JSON.stringify({ titleId });
  },
});
const selectedOrgDuty = computed({
  get: () => ruleConfig().dutyId || "",
  set: (dutyId: string) => {
    if (selectedAssignmentRule.value)
      selectedAssignmentRule.value.resolverConfig = JSON.stringify({ dutyId });
  },
});
const selectedApprovalAuthority = computed({
  get: () => ruleConfig().approvalAuthorityId || "",
  set: (approvalAuthorityId: string) => {
    if (selectedAssignmentRule.value)
      selectedAssignmentRule.value.resolverConfig = JSON.stringify({
        approvalAuthorityId,
      });
  },
});
const selectedFormAccountField = computed({
  get: () => ruleConfig().fieldKey || "",
  set: (fieldKey: string) => {
    if (selectedAssignmentRule.value)
      selectedAssignmentRule.value.resolverConfig = JSON.stringify({
        fieldKey,
      });
  },
});
const ensureSelectedAssignmentRule = () => {
  if (!selectedTask.value || selectedVersion.value?.versionStatus !== "DRAFT")
    return;
  selectedVersion.value.assignmentRules ||= [];
  if (!selectedAssignmentRule.value) {
    selectedVersion.value.assignmentRules.push({
      taskDefKey: selectedTask.value.id,
      ruleSeq: 1,
      resolverType: "DIRECT_MANAGER",
      resolverConfig: "{}",
      fallbackConfig: null,
      maxResults: 100,
      status: "ACTIVE",
    });
  }
};
const ensureSelectedTaskPolicy = () => {
  if (
    !selectedTask.value ||
    !selectedVersion.value ||
    selectedVersion.value.versionStatus !== "DRAFT"
  )
    return;
  selectedVersion.value.taskPolicies ||= [];
  if (selectedTaskPolicy.value) {
    selectedTaskPolicy.value.taskName =
      selectedTask.value.businessObject?.name || selectedTask.value.id;
    return;
  }
  selectedVersion.value.taskPolicies.push({
    taskDefKey: selectedTask.value.id,
    taskName: selectedTask.value.businessObject?.name || selectedTask.value.id,
    assignmentMode: "ASSIGNEE",
    selfApprovalPolicy: "SKIP_TO_NEXT",
    duplicatePolicy: "MERGE_CONSECUTIVE",
    allowReject: "Y",
    allowReturn: "N",
    allowTransfer: "N",
    allowAddSign: "N",
    allowParallelAddSign: "N",
    parallelAddSignMaxMembers: 10,
    parallelAddSignCommentRequired: "Y",
    commentRequired: "ON_REJECT_RETURN",
    dueHours: null,
    reminderBeforeHours: null,
  });
};
const selectedFormValue = computed(() => {
  const rule = selectedTaskRule.value;
  return rule ? `${rule.formId}::${rule.formVersionNo}` : "";
});
const selectedPublishedForm = computed(() =>
  publishedForms.value.find(
    (item: any) =>
      item.formId === selectedTaskRule.value?.formId &&
      item.formVersionNo === selectedTaskRule.value?.formVersionNo,
  ),
);
const selectedFormFields = computed(() => {
  const content = selectedPublishedForm.value?.schemaContent;
  if (!content) return [];
  try {
    const result: Array<{ value: string; label: string }> = [];
    const collect = (components: any[] = [], insideGrid = false) => {
      for (const component of components) {
        const nestedGrid =
          insideGrid || ["datagrid", "editgrid"].includes(component?.type);
        if (component?.key && component?.input !== false && !insideGrid)
          result.push({
            value: component.key,
            label: `${component.label || component.key}／${component.key}`,
          });
        collect(component?.components, nestedGrid);
        for (const column of Array.isArray(component?.columns)
          ? component.columns
          : [])
          collect(column?.components, nestedGrid);
        for (const row of Array.isArray(component?.rows) ? component.rows : [])
          for (const cell of Array.isArray(row) ? row : [])
            collect(cell?.components, nestedGrid);
      }
    };
    collect(JSON.parse(content).components || []);
    return result;
  } catch {
    return [];
  }
});
const conditionSchemaContent = computed(() => {
  const bindings = selectedVersion.value?.taskForms || [];
  const schemas = bindings
    .map(
      (binding: any) =>
        publishedForms.value.find(
          (item: any) =>
            item.formId === binding.formId &&
            item.formVersionNo === binding.formVersionNo,
        )?.schemaContent,
    )
    .filter(Boolean);
  if (!schemas.length || schemas.length !== bindings.length) return "";
  const catalogs = schemas.map((content: string) => {
    const fields = new Map<string, any>();
    const collect = (components: any[] = [], insideGrid = false) => {
      for (const component of components) {
        const nestedGrid =
          insideGrid || ["datagrid", "editgrid"].includes(component?.type);
        if (component?.key && component?.input !== false && !insideGrid)
          fields.set(component.key, component);
        collect(component?.components, nestedGrid);
        for (const column of Array.isArray(component?.columns)
          ? component.columns
          : [])
          collect(column?.components, nestedGrid);
        for (const row of Array.isArray(component?.rows) ? component.rows : [])
          for (const cell of Array.isArray(row) ? row : [])
            collect(cell?.components, nestedGrid);
      }
    };
    collect(JSON.parse(content).components || []);
    return fields;
  });
  const common = [...catalogs[0].entries()]
    .filter(([key]) => catalogs.every((catalog) => catalog.has(key)))
    .map(([, component]) => component);
  return JSON.stringify({ display: "form", components: common });
});
const groovySchemaContent = computed(() => {
  const forms = selectedVersion.value?.taskForms || [];
  const keys = new Set(
    forms.map((binding: any) => `${binding.formId}:${binding.formVersionNo}`),
  );
  if (keys.size !== 1) return "";
  const binding = forms[0];
  return (
    publishedForms.value.find(
      (item: any) =>
        item.formId === binding.formId &&
        item.formVersionNo === binding.formVersionNo,
    )?.schemaContent || ""
  );
});
const loadPublishedForms = async () => {
  if (!form.value.tenantId) return;
  const response = await post("/published-form-options", {
    tenantId: form.value.tenantId,
  });
  publishedForms.value = response.data?.value || [];
};
const loadProcessCategories = async () => {
  processCategories.value = [];
  if (!form.value.tenantId) return;
  const response = await post("/category-options", {
    tenantId: form.value.tenantId,
  });
  processCategories.value = response.data?.value || [];
  if (
    !processCategories.value.some(
      (item: any) => item.categoryCode === form.value.category,
    )
  )
    form.value.category = "";
};
const loadCategoryList = async () => {
  categoryRows.value = [];
  if (!form.value.tenantId) return;
  const response = await post("/category/list", {
    tenantId: form.value.tenantId,
  });
  categoryRows.value = response.data?.value || [];
};
const resetCategoryEditor = () => {
  categoryEditor.value = newCategory();
};
const editCategory = (item: any) => {
  categoryEditor.value = { ...item };
};
const saveCategory = async () => {
  categoryEditor.value.tenantId = form.value.tenantId;
  if (
    !categoryEditor.value.categoryCode?.trim() ||
    !categoryEditor.value.categoryLabel?.trim()
  ) {
    toast.warning("請輸入分類代碼與名稱");
    return;
  }
  const response = await post("/category/save", categoryEditor.value);
  if (!showResponse(response)) return;
  categoryRows.value = response.data?.value || [];
  await loadProcessCategories();
  resetCategoryEditor();
};
const deactivateCategory = async (item: any) => {
  const response = await post("/category/deactivate", { oid: item.oid });
  if (!showResponse(response)) return;
  categoryRows.value = response.data?.value || [];
  await loadProcessCategories();
  resetCategoryEditor();
};
const tenantChanged = async () => {
  form.value.category = "";
  resetCategoryEditor();
  await Promise.all([
    loadProcessCategories(),
    loadCategoryList(),
    loadPublishedForms(),
    loadResolverOptions(),
  ]);
};
const loadResolverOptions = async () => {
  if (!form.value.tenantId) return;
  const [
    accountResponse,
    groupResponse,
    levelResponse,
    titleResponse,
    dutyResponse,
    unitResponse,
  ] = await Promise.all([
    post("/resolver-account-options", { tenantId: form.value.tenantId }),
    post("/approval-group-options", { tenantId: form.value.tenantId }),
    post("/approval-level-options", { tenantId: form.value.tenantId }),
    post("/org-title-options", { tenantId: form.value.tenantId }),
    post("/org-duty-options", { tenantId: form.value.tenantId }),
    post("/org-unit-options", { tenantId: form.value.tenantId }),
  ]);
  resolverAccounts.value = accountResponse.data?.value || [];
  approvalGroups.value = groupResponse.data?.value || [];
  approvalLevels.value = levelResponse.data?.value || [];
  orgTitles.value = titleResponse.data?.value || [];
  orgDuties.value = dutyResponse.data?.value || [];
  orgUnits.value = unitResponse.data?.value || [];
};
const bindModelerEvents = () => {
  const selectElement = (element: any) => {
    element = element?.labelTarget || element;
    selectedElement.value = element || null;
    selectedTask.value = is(element, "bpmn:UserTask") ? element : null;
    selectedSystemTask.value =
      is(element, "bpmn:ServiceTask") &&
      ["DATA_ACTION", "GROOVY"].includes(element?.businessObject?.taskType)
        ? element
        : null;
    selectedFlow.value = is(element, "bpmn:SequenceFlow") ? element : null;
    ensureSelectedTaskPolicy();
    ensureSelectedAssignmentRule();
  };
  modeler.get("eventBus").on("selection.changed", (event: any) => {
    selectElement(event.newSelection?.[0]);
  });
  modeler.get("eventBus").on("element.click", (event: any) => {
    selectElement(event.element);
  });
  modeler.get("eventBus").on("element.changed", (event: any) => {
    // bpmn-js mutates its own objects in place. Keep Vue proxies out of the model.
    for (const selection of [selectedElement, selectedTask, selectedSystemTask, selectedFlow]) {
      if (!event.element || selection.value?.id !== event.element.id) continue;
      if (selection.value === event.element) triggerRef(selection);
      else selection.value = event.element;
    }
  });
};
const changeSelectedForm = (event: Event) => {
  if (!selectedTask.value || selectedVersion.value?.versionStatus !== "DRAFT")
    return;
  const value = (event.target as HTMLSelectElement).value;
  const remaining = (selectedVersion.value.taskForms || []).filter(
    (item: any) => item.taskDefKey !== selectedTask.value.id,
  );
  if (value) {
    const [formId, formVersionNo] = value.split("::");
    remaining.push({
      taskDefKey: selectedTask.value.id,
      formId,
      formVersionNo: Number(formVersionNo),
      fieldPolicy: '{"default":"READ","fields":{}}',
    });
  }
  selectedVersion.value.taskForms = remaining;
};
const currentTaskForms = () => {
  if (!modeler || !selectedVersion.value) return [];
  const taskKeys = new Set(
    modeler
      .get("elementRegistry")
      .filter((item: any) => is(item, "bpmn:UserTask"))
      .map((item: any) => item.id),
  );
  return (selectedVersion.value.taskForms || []).filter((item: any) =>
    taskKeys.has(item.taskDefKey),
  );
};
const currentTaskPolicies = () => {
  if (!modeler || !selectedVersion.value) return [];
  const taskKeys = new Set(
    modeler
      .get("elementRegistry")
      .filter((item: any) => is(item, "bpmn:UserTask"))
      .map((item: any) => item.id),
  );
  return (selectedVersion.value.taskPolicies || []).filter((item: any) =>
    taskKeys.has(item.taskDefKey),
  );
};
const currentAssignmentRules = () => {
  if (!modeler || !selectedVersion.value) return [];
  const taskKeys = new Set(
    modeler
      .get("elementRegistry")
      .filter((item: any) => is(item, "bpmn:UserTask"))
      .map((item: any) => item.id),
  );
  return (selectedVersion.value.assignmentRules || []).filter((item: any) =>
    taskKeys.has(item.taskDefKey),
  );
};
const conditionFieldKeys = () => {
  const keys = new Set<string>();
  const collect = (components: any[] = [], insideGrid = false) => {
    for (const component of components) {
      const nestedGrid = insideGrid || component?.type === "datagrid";
      if (component?.key && component?.input !== false && !insideGrid)
        keys.add(component.key);
      collect(component?.components, nestedGrid);
      for (const column of Array.isArray(component?.columns)
        ? component.columns
        : [])
        collect(column?.components, nestedGrid);
      for (const row of Array.isArray(component?.rows) ? component.rows : [])
        for (const cell of Array.isArray(row) ? row : [])
          collect(cell?.components, nestedGrid);
    }
  };
  try {
    collect(JSON.parse(conditionSchemaContent.value || "{}").components || []);
  } catch {
    return new Set<string>();
  }
  return keys;
};
const validateSequenceFlows = () => {
  if (!modeler) return true;
  const fieldKeys = conditionFieldKeys();
  const elements = modeler.get("elementRegistry").getAll();
  for (const gateway of elements.filter(
    (item: any) =>
      is(item, "bpmn:ExclusiveGateway") || is(item, "bpmn:InclusiveGateway"),
  )) {
    const outgoing = gateway.outgoing || [];
    if (outgoing.length <= 1) continue;
    if (outgoing.length > 1 && !gateway.businessObject?.default) {
      toast.warning(
        `${gateway.businessObject?.name || gateway.id} 必須設定 Default Flow`,
      );
      return false;
    }
    for (const flow of outgoing) {
      const businessObject = flow.businessObject;
      const isDefault = gateway.businessObject?.default?.id === flow.id;
      const body = businessObject?.conditionExpression?.body?.trim() || "";
      if (isDefault && body) {
        toast.warning(
          `${businessObject?.name || flow.id} 是 Default Flow，不可同時設定條件`,
        );
        return false;
      }
      if (!isDefault && !body) {
        toast.warning(`${businessObject?.name || flow.id} 尚未設定分流條件`);
        return false;
      }
      for (const fieldName of body.matchAll(
        /flowmintFormData\.([A-Za-z][A-Za-z0-9_]*)/g,
      )) {
        if (!fieldKeys.has(fieldName[1])) {
          const missing = missingFormMessage(selectedVersion.value?.taskForms || [], publishedForms.value);
          if (missing) {
            toast.warning(escapeQifuHtmlMsg(missing));
            return false;
          }
          toast.warning(
            `${businessObject?.name || flow.id} 引用了不存在的表單欄位 ${fieldName[1]}`,
          );
          return false;
        }
      }
    }
  }
  return true;
};
const ensureSequenceFlowLabels = () => {
  if (!modeler || selectedVersion.value?.versionStatus !== "DRAFT") return;
  const modeling = modeler.get("modeling");
  const flows = modeler
    .get("elementRegistry")
    .filter((item: any) => is(item, "bpmn:SequenceFlow"));
  for (const flow of flows) {
    if (flow.businessObject?.name) continue;
    const isDefault = flow.source?.businessObject?.default?.id === flow.id;
    const body = flow.businessObject?.conditionExpression?.body || "";
    if (!isDefault && !body) continue;
    const readable = isDefault
      ? "其他／預設"
      : body
          .replace(/^\$\{/, "")
          .replace(/\}$/, "")
          .replaceAll("flowmintFormData.", "")
          .replaceAll(" == ", " = ")
          .replaceAll(" && ", " 且 ")
          .replaceAll(" || ", " 或 ");
    modeling.updateProperties(flow, {
      name: readable.length > 80 ? `${readable.slice(0, 77)}…` : readable,
    });
  }
};
const openVersion = async (version: any) => {
  clearResolverPreview();
  draftOpenBaseline = null;
  importedBundlePending.value = false;
  publishError.value = "";
  selectedVersion.value = version;
  selectedElement.value = null;
  selectedTask.value = null;
  selectedSystemTask.value = null;
  selectedFlow.value = null;
  await nextTick();
  if (!modeler && canvas.value) {
    modeler = new BpmnModeler({
      container: canvas.value,
      additionalModules: [flowmintBpmnModule],
      moddleExtensions: { flowmint: flowmintModdle },
      flowmint: {
        groovyAvailable: () =>
          !!selectedVersion.value?.groovyDraftEnabled &&
          selectedVersion.value?.versionStatus === "DRAFT",
      },
    });
    bindModelerEvents();
  }
  if (modeler && version?.bpmnXml) {
    await modeler.importXML(version.bpmnXml);
    for (const binding of version.groovyBindings || []) {
      const element = modeler.get("elementRegistry").get(binding.nodeId);
      if (
        element?.businessObject?.taskType === "GROOVY" &&
        element.businessObject.bindingId === binding.bindingId
      ) {
        element.businessObject.$groovyBinding = JSON.parse(
          JSON.stringify(binding),
        );
      }
    }
    modeler.get("palette")._update();
    ensureSequenceFlowLabels();
    modeler.get("canvas").zoom("fit-viewport");
  }
  if (version?.versionStatus === "DRAFT" && modeler) {
    draftOpenBaseline = {
      oid: version.oid,
      xml: (await modeler.saveXML({ format: true })).xml,
      scripts: scriptState(),
      settings: cloneSettings(draftSettings(version)),
    };
  }
};
const requestOpenVersion = async (version: any) => {
  const current = selectedVersion.value;
  if (!current || current.oid === version.oid) return;
  const baseline = draftOpenBaseline;
  if (current.versionStatus !== "DRAFT" || !baseline || !modeler) {
    await openVersion(version);
    return;
  }
  try {
    const xml = (await modeler.saveXML({ format: true })).xml;
    const settingsChanged =
      JSON.stringify(draftSettings(current)) !== JSON.stringify(baseline.settings);
    if (xml === baseline.xml && !settingsChanged && scriptState() === baseline.scripts) {
      await openVersion(version);
      return;
    }
    await confirmFire(
      "目前草稿有未儲存變更。請先儲存草稿；若要放棄圖形與節點設定的變更，按確定切換版本。",
      async () => {
        Object.assign(current, cloneSettings(baseline.settings));
        await openVersion(version);
      },
      null,
    );
  } catch (error: any) {
    toast.warning(error?.message || "無法切換流程版本");
  }
};
const masterState = (value: any) => ({
  processName: value.processName ?? null,
  category: value.category ?? null,
  processSortOrder: value.processSortOrder ?? null,
  description: value.description ?? null,
});
let savedMasterState = masterState({});
const masterChanged = () =>
  JSON.stringify(masterState(form.value)) !== JSON.stringify(savedMasterState);
const apply = async (value: any) => {
  savedMasterState = masterState(value);
  form.value = value;
  resetCategoryEditor();
  await loadProcessCategories();
  await loadCategoryList();
  await loadPublishedForms();
  await loadResolverOptions();
  const draft = value.versions?.find(
    (item: any) => item.versionStatus === "DRAFT",
  );
  await openVersion(draft || value.versions?.[0]);
};
const load = async () => {
  if (!props.edit) return;
  showLoading();
  try {
    const response = await post("/load", { oid: route.params.id });
    if (!responseOk(response)) {
      toast.warning(
        escapeQifuHtmlMsg(response.data?.message || "載入流程失敗"),
      );
      return;
    }
    checkFields.value = {};
    await apply(response.data.value);
  } catch (error: any) {
    toast.error(error?.message || "載入流程失敗");
  } finally {
    hideLoading();
  }
};
const clear = () => {
  checkFields.value = {};
  form.value = newForm();
};
const validate = () => {
  const fields: Record<string, string> = {};
  if (!form.value.tenantId) fields.tenantId = "請選擇 Tenant";
  if (!form.value.processKey) fields.processKey = "請輸入流程代碼";
  else if (!/^[A-Za-z][A-Za-z0-9_-]*$/.test(form.value.processKey))
    fields.processKey =
      "流程代碼須以英文字母開頭，且只能包含英數字、底線或連字號";
  if (!form.value.processName?.trim()) fields.processName = "請輸入流程名稱";
  if (!form.value.category) fields.category = "請選擇流程分類";
  checkFields.value = fields;
  if (Object.keys(fields).length) {
    toast.warning(Object.values(fields)[0]);
    return false;
  }
  return true;
};
const groovyNodes = () =>
  modeler
    .get("elementRegistry")
    .filter(
      (element: any) =>
        element.businessObject?.$type === "bpmn:ServiceTask" &&
        element.businessObject?.taskType === "GROOVY" &&
        !element.labelTarget,
    );
// Scripts live outside BPMN XML. Incomplete imports must still open.
const scriptState = () =>
  JSON.stringify(
    groovyNodes().map((node: any) => [node.id, node.businessObject.$groovyBinding]),
  );
const currentGroovyBindings = (): GroovyBinding[] => {
  if (!modeler) return [];
  return groovyNodes().map((element: any) => {
    const binding = element.businessObject.$groovyBinding;
    if (!binding)
      throw new Error(
        `Groovy 節點 ${element.id} 缺少腳本，請載入完整流程版本；不可只匯入 XML。`,
      );
    return JSON.parse(JSON.stringify({ ...binding, nodeId: element.id }));
  });
};
const prepareGroovyPreview: PrepareGroovyPreview = async (
  binding,
  sampleInput,
) => {
  const version = selectedVersion.value;
  const designer = modeler;
  if (
    !designer ||
    version?.versionStatus !== "DRAFT" ||
    !version.groovyDraftEnabled ||
    !Number.isInteger(version.lockVersion)
  )
    throw new Error("請先載入已儲存的 Groovy 流程草稿。");
  const lockVersion = version.lockVersion;
  const groovyBindings = previewBindings(currentGroovyBindings(), binding);
  const { xml } = await designer.saveXML({ format: true });
  if (
    designer !== modeler ||
    version !== selectedVersion.value ||
    lockVersion !== version.lockVersion
  )
    throw new Error("流程版本已變更，請重新開啟編輯器。");
  return {
    oid: version.oid,
    expectedLockVersion: lockVersion,
    bpmnXml: xml,
    groovyBindings,
    nodeId: binding.nodeId,
    sampleInput,
  };
};
const versionSnapshot = async () => ({
  ...selectedVersion.value,
  bpmnXml: (await modeler.saveXML({ format: true })).xml,
  taskForms: currentTaskForms(),
  taskPolicies: currentTaskPolicies(),
  assignmentRules: currentAssignmentRules(),
  startPolicies: selectedVersion.value.startPolicies || [],
  groovyBindings: currentGroovyBindings(),
});
const exportVersionBundle = async () => {
  if (!selectedVersion.value || !modeler || bundleBusy.value) return;
  bundleBusy.value = true;
  try {
    const snapshot =
      selectedVersion.value.versionStatus === "DRAFT"
        ? await versionSnapshot()
        : selectedVersion.value;
    const bundle = createProcessVersionBundle(
      form.value.tenantId,
      form.value.processKey,
      snapshot,
    );
    await validateProcessBundleDiagram(bundle, modeler.get("moddle"), true);
    const url = URL.createObjectURL(
      new Blob([serializeProcessVersionBundle(bundle)], {
        type: "application/json",
      }),
    );
    const link = document.createElement("a");
    link.href = url;
    link.download = `${form.value.processKey}-v${snapshot.versionNo}.flowmint.json`;
    document.body.append(link);
    link.click();
    link.remove();
    window.setTimeout(() => URL.revokeObjectURL(url), 1000);
    toast.success("已匯出完整流程版本檔");
  } catch (error: any) {
    toast.warning(escapeQifuHtmlMsg(error?.message || "匯出流程版本失敗"));
  } finally {
    bundleBusy.value = false;
  }
};
const importVersionBundle = async (event: Event) => {
  const input = event.target as HTMLInputElement;
  const file = input.files?.[0];
  input.value = "";
  const target = selectedVersion.value;
  if (
    !file ||
    !modeler ||
    bundleBusy.value ||
    target?.versionStatus !== "DRAFT"
  )
    return;
  bundleBusy.value = true;
  try {
    if (file.size > MAX_PROCESS_BUNDLE_BYTES)
      throw new Error("流程版本檔最多 16 MiB");
    const bundle = parseProcessVersionBundle(
      await file.text(),
      form.value.tenantId,
      form.value.processKey,
    );
    await validateProcessBundleDiagram(
      bundle,
      modeler.get("moddle"),
      !!target.groovyDraftEnabled,
    );
    if (selectedVersion.value !== target)
      throw new Error("目前版本已切換，請重新選擇匯入檔案");
    await confirmFire(
      "匯入將取代目前草稿的圖形、腳本與簽核配置，並清除圖形復原紀錄；仍須儲存才會寫入。確定匯入？",
      () => applyVersionBundle(bundle, target),
      null,
    );
  } catch (error: any) {
    toast.warning(escapeQifuHtmlMsg(error?.message || "匯入流程版本失敗"));
  } finally {
    bundleBusy.value = false;
  }
};
const applyVersionBundle = async (
  bundle: ProcessVersionBundle,
  target: any,
) => {
  if (
    selectedVersion.value !== target ||
    target.versionStatus !== "DRAFT" ||
    !canvas.value
  )
    throw new Error("目前草稿已切換，請重新匯入");
  // Render to a separate modeler so a rendering failure preserves the current editor and undo stack.
  let staged: any = null;
  const createStagedModeler = () =>
    new BpmnModeler({
      container: document.createElement("div"),
      additionalModules: [flowmintBpmnModule],
      moddleExtensions: { flowmint: flowmintModdle },
      flowmint: {
        groovyAvailable: () =>
          !!selectedVersion.value?.groovyDraftEnabled &&
          selectedVersion.value?.versionStatus === "DRAFT",
      },
    } as any);
  let installed = false;
  showLoading();
  try {
    staged = await stageProcessBundleModeler(bundle, createStagedModeler);
    if (
      selectedVersion.value !== target ||
      target.versionStatus !== "DRAFT" ||
      !canvas.value
    )
      throw new Error("目前草稿已切換，請重新匯入");
    staged.attachTo(canvas.value);
    const previous = modeler;
    modeler = staged;
    installed = true;
    Object.assign(target, {
      bpmnXml: bundle.bpmnXml,
      taskForms: bundle.taskForms,
      taskPolicies: bundle.taskPolicies,
      assignmentRules: bundle.assignmentRules,
      startPolicies: bundle.startPolicies,
      groovyBindings: bundle.groovyBindings,
    });
    selectedElement.value = null;
    selectedTask.value = null;
    selectedSystemTask.value = null;
    selectedFlow.value = null;
    bindModelerEvents();
    previous.destroy();
    modeler.get("canvas").zoom("fit-viewport");
    clearResolverPreview();
    importedBundlePending.value = true;
    const missing = missingFormMessage(bundle.taskForms, publishedForms.value);
    if (missing) toast.warning(escapeQifuHtmlMsg("已匯入至畫面草稿，尚未儲存。" + missing));
    else toast.success("已匯入至畫面草稿，請按儲存草稿完成保存");
  } finally {
    if (!installed) staged?.destroy();
    hideLoading();
  }
};
const save = async () => {
  if (!validate() || !validateSequenceFlows()) return;
  showLoading();

  try {
    const draftOid =
      selectedVersion.value?.versionStatus === "DRAFT"
        ? selectedVersion.value.oid
        : "";
    const draftXml =
      draftOid && modeler ? (await modeler.saveXML({ format: true })).xml : "";
    const draftGroovyBindings = draftOid ? currentGroovyBindings() : [];
    const expectedLockVersion = selectedVersion.value?.lockVersion;
    const draftTaskForms = draftOid ? currentTaskForms() : [];
    const draftTaskPolicies = draftOid ? currentTaskPolicies() : [];
    const draftAssignmentRules = draftOid ? currentAssignmentRules() : [];
    const draftStartPolicies = draftOid
      ? selectedVersion.value.startPolicies || []
      : [];
    if (draftOid && !draftXml) throw new Error("無法取得流程草稿，請確認設計器已載入");
    const draft = draftOid ? {
      oid: draftOid,
      bpmnXml: draftXml,
      taskForms: draftTaskForms,
      taskPolicies: draftTaskPolicies,
      assignmentRules: draftAssignmentRules,
      startPolicies: draftStartPolicies,
      groovyBindings: draftGroovyBindings,
      expectedLockVersion,
    } : null;
    const master = {
      oid: form.value.oid,
      tenantId: form.value.tenantId,
      processKey: form.value.processKey,
      ...masterState(form.value),
      expectedMaster: savedMasterState,
    };
    const response = !props.edit
      ? await post("/save", form.value)
      : draft
        ? await post("/version/save-draft", {
            ...draft,
            master: masterChanged() ? master : undefined,
          })
        : await post("/update", master);
    checkFields.value = response.data?.checkFields || {};
    if (!showResponse(response)) return;
    if (!props.edit) {
      router.push(
        PageConstants.frontendNamespace + "/edit/" + response.data.value.oid,
      );
      return;
    }
    await apply(response.data.value);
  } catch (error: any) {
    toast.error(error?.message || "儲存流程失敗");
  } finally {
    hideLoading();
  }
};
const createVersion = async () => {
  showLoading();
  try {
    const response = await post("/version/create", { oid: form.value.oid });
    if (showResponse(response)) await apply(response.data.value);
  } finally {
    hideLoading();
  }
};
const readPreviewForm = (): Record<string, unknown> | null => {
  try {
    const value = JSON.parse(previewFormData.value || "{}");
    if (value && typeof value === "object" && !Array.isArray(value))
      return value;
  } catch {
    // Invalid JSON and non-object inputs share the same correction.
  }
  toast.warning("測試表單資料必須是有效的 JSON 物件，例如 {}");
  return null;
};
const confirmPublish = () => {
  if (masterChanged()) {
    toast.warning("基本資料有未儲存的變更，請先按「儲存草稿」再發布。");
    return;
  }
  return confirmFire(
    "發布後此版本不可再修改，確定發布？",
    publish,
    selectedVersion.value.oid,
  );
};
const publish = async () => {
  if (!selectedVersion.value || selectedVersion.value.versionStatus !== "DRAFT")
    return;
  publishError.value = "";
  if (!validateSequenceFlows()) return;
  const formData = readPreviewForm();
  if (!formData) return;
  const initiatorAccount = previewAccount.value.trim();
  const oid = selectedVersion.value.oid;
  const expectedLockVersion = selectedVersion.value.lockVersion;
  showLoading();
  try {
    const xml = (await modeler.saveXML({ format: true })).xml;
    if (selectedVersion.value?.oid !== oid) return;
    let response = await post("/version/save-draft", {
      oid,
      bpmnXml: xml,
      taskForms: currentTaskForms(),
      taskPolicies: currentTaskPolicies(),
      assignmentRules: currentAssignmentRules(),
      startPolicies: selectedVersion.value.startPolicies || [],
      groovyBindings: currentGroovyBindings(),
      expectedLockVersion,
    });
    if (selectedVersion.value?.oid !== oid) return;
    if (!responseOk(response)) {
      publishError.value = response.data?.message || "草稿儲存失敗";
      return;
    }
    const savedVersion = response.data?.value?.versions?.find(
      (version: any) => version.oid === oid,
    );
    if (!Number.isInteger(savedVersion?.lockVersion)) {
      publishError.value = "無法確認草稿版本，請重新載入後再發布";
      return;
    }
    selectedVersion.value.lockVersion = savedVersion.lockVersion;
    response = await post("/version/publish", {
      oid,
      expectedLockVersion: savedVersion.lockVersion,
      initiatorAccount,
      formData,
    });
    if (selectedVersion.value?.oid !== oid) return;
    if (!responseOk(response)) {
      publishError.value = response.data?.message || "發布失敗";
      return;
    }
    if (showResponse(response)) await apply(response.data.value);
  } finally {
    hideLoading();
  }
};
const previewResolvers = async () => {
  clearResolverPreview();
  const generation = previewGeneration;
  if (!selectedVersion.value || !previewAccount.value.trim()) {
    toast.warning("請輸入測試申請人的帳號");
    return;
  }
  const formData = readPreviewForm();
  if (!formData) return;
  showLoading();
  try {
    const response = await post("/resolver-preview", {
      versionOid: selectedVersion.value.oid,
      initiatorAccount: previewAccount.value.trim(),
      variables: { form: formData },
    });
    if (generation !== previewGeneration) return;
    if (!responseOk(response)) {
      showResponse(response);
      return;
    }
    resolverPreview.value = response.data?.value || [];
  } finally {
    hideLoading();
  }
};
const deactivate = async () => {
  showLoading();
  try {
    const response = await post("/deactivate", { oid: form.value.oid });
    if (showResponse(response)) await apply(response.data.value);
  } finally {
    hideLoading();
  }
};
onMounted(async () => {
  tenants.value = (await post("/tenant-options")).data?.value || [];
  if (!props.edit && tenants.value.length === 1)
    form.value.tenantId = tenants.value[0].value;
  if (!props.edit) await tenantChanged();
  await load();
});
onBeforeUnmount(() => modeler?.destroy());
</script>

<template>
  <BpmnDesignerHelp ref="designerHelp" />
  <Toolbar
    :progId="props.edit ? PageConstants.EditId : PageConstants.CreateId"
    :description="
      props.edit
        ? '編輯流程基本資料與 BPMN 版本。流程代碼與 Tenant 建立後固定；只有草稿版本可以修改。發布會先驗證 BPMN 並部署至 Flowable，發布成功後該版本即鎖定，後續異動必須建立新版本。'
        : '建立流程穩定主檔。儲存後系統會自動建立第 1 版 BPMN 草稿，再進入編輯頁使用視覺化設計器調整、驗證及發布。流程代碼建立後不可修改。'
    "
    refreshFlag="Y"
    backFlag="Y"
    saveFlag="Y"
    @refreshMethod="props.edit ? load() : clear()"
    @backMethod="router.back()"
    @saveMethod="save"
  />
  <div class="card">
    <div class="card-body">
      <div class="alert alert-info">
        草稿可反覆儲存；「發布草稿」會先保存畫布、由 Flowable 驗證
        XML，再建立正式部署。請點選 UserTask 設定顯示表單及 Task Policy；點選
        Gateway 出線可設定表單欄位分流條件與 Default Flow。一個 UserTask
        只能選一張同 Tenant
        已發布的表單。已發布版本只能檢視，請按「建立新版本」複製最新版後再修改。
      </div>
      <div class="row g-3">
        <div class="col-md-3">
          <label class="form-label">Tenant</label
          ><select
            v-model="form.tenantId"
            @change="tenantChanged"
            :disabled="props.edit"
            :class="[
              'form-select',
              checkInvalid('tenantId', checkFields) ? 'is-invalid' : '',
            ]"
          >
            <option value="">請選擇 Tenant</option>
            <option
              v-for="item in tenants"
              :key="item.value"
              :value="item.value"
            >
              {{ item.label }}
            </option>
          </select>
          <div class="invalid-feedback">
            {{ invalidFeedback("tenantId", checkFields) }}
          </div>
        </div>
        <div class="col-md-3">
          <label class="form-label">流程代碼</label
          ><input
            v-model="form.processKey"
            :disabled="props.edit"
            :class="[
              'form-control',
              checkInvalid('processKey', checkFields) ? 'is-invalid' : '',
            ]"
          />
          <div class="invalid-feedback">
            {{ invalidFeedback("processKey", checkFields) }}
          </div>
        </div>
        <div class="col-md-3">
          <label class="form-label">流程名稱</label
          ><input
            v-model="form.processName"
            :class="[
              'form-control',
              checkInvalid('processName', checkFields) ? 'is-invalid' : '',
            ]"
          />
          <div class="invalid-feedback">
            {{ invalidFeedback("processName", checkFields) }}
          </div>
        </div>
        <div class="col-md-3">
          <label class="form-label">分類</label
          ><select
            v-model="form.category"
            :class="[
              'form-select',
              checkInvalid('category', checkFields) ? 'is-invalid' : '',
            ]"
          >
            <option value="">請選擇分類</option>
            <option
              v-for="item in processCategories"
              :key="item.categoryCode"
              :value="item.categoryCode"
            >
              {{ item.categoryLabel }}（{{ item.categoryCode }}）
            </option>
          </select>
          <div class="invalid-feedback">
            {{ invalidFeedback("category", checkFields) }}
          </div>
        </div>
        <div class="col-md-2">
          <label class="form-label">分類內排序</label>
          <input
            v-model.number="form.processSortOrder"
            type="number"
            min="0"
            class="form-control"
          />
        </div>
        <div class="col-md-2">
          <label class="form-label">狀態</label
          ><input :value="form.status" disabled class="form-control" />
        </div>
        <div class="col-md-10">
          <label class="form-label">說明</label
          ><input
            v-model="form.description"
            maxlength="500"
            class="form-control"
          />
        </div>
        <div class="col-12">
          <details class="border rounded p-3 bg-light">
            <summary class="fw-semibold">流程分類管理</summary>
            <p class="small text-secondary mt-2 mb-3">
              分類名稱、圖示與排序儲存於 Tenant 分類主檔，新增分類不需修改 Java
              或 Vue。
            </p>
            <div class="row g-2 align-items-end mb-3">
              <div class="col-md-2">
                <label class="form-label">分類代碼</label>
                <input
                  v-model.trim="categoryEditor.categoryCode"
                  :disabled="Boolean(categoryEditor.oid)"
                  class="form-control"
                  placeholder="CATEGORY_CODE"
                />
              </div>
              <div class="col-md-3">
                <label class="form-label">顯示名稱</label>
                <input
                  v-model.trim="categoryEditor.categoryLabel"
                  class="form-control"
                />
              </div>
              <div class="col-md-2">
                <label class="form-label">Bootstrap Icon</label>
                <input
                  v-model.trim="categoryEditor.iconCode"
                  class="form-control"
                  placeholder="grid"
                />
              </div>
              <div class="col-md-2">
                <label class="form-label">排序</label>
                <input
                  v-model.number="categoryEditor.sortOrder"
                  type="number"
                  min="0"
                  class="form-control"
                />
              </div>
              <div class="col-md-3 d-flex gap-2">
                <button
                  type="button"
                  class="btn btn-outline-primary"
                  @click="saveCategory"
                >
                  {{ categoryEditor.oid ? "更新分類" : "新增分類" }}
                </button>
                <button
                  type="button"
                  class="btn btn-outline-secondary"
                  @click="resetCategoryEditor"
                >
                  清除
                </button>
              </div>
            </div>
            <div class="table-responsive">
              <table class="table table-sm align-middle mb-0">
                <thead>
                  <tr>
                    <th>代碼</th>
                    <th>名稱</th>
                    <th>圖示</th>
                    <th>排序</th>
                    <th>狀態</th>
                    <th></th>
                  </tr>
                </thead>
                <tbody>
                  <tr v-for="item in categoryRows" :key="item.oid">
                    <td>
                      <code>{{ item.categoryCode }}</code>
                    </td>
                    <td>{{ item.categoryLabel }}</td>
                    <td>
                      <i
                        v-if="item.iconCode"
                        :class="`bi bi-${item.iconCode}`"
                      ></i>
                      {{ item.iconCode || "—" }}
                    </td>
                    <td>{{ item.sortOrder }}</td>
                    <td>{{ item.status }}</td>
                    <td class="text-end">
                      <button
                        type="button"
                        class="btn btn-sm btn-outline-secondary me-2"
                        @click="editCategory(item)"
                      >
                        編輯
                      </button>
                      <button
                        v-if="item.status === 'ACTIVE'"
                        type="button"
                        class="btn btn-sm btn-outline-danger"
                        @click="
                          confirmFire(
                            `確定停用分類「${item.categoryLabel}」？`,
                            deactivateCategory,
                            item,
                          )
                        "
                      >
                        停用
                      </button>
                    </td>
                  </tr>
                  <tr v-if="!categoryRows.length">
                    <td colspan="6" class="text-center text-secondary py-3">
                      此 Tenant 尚未建立流程分類
                    </td>
                  </tr>
                </tbody>
              </table>
            </div>
          </details>
        </div>
        <div class="col-12 d-flex gap-2">
          <button type="button" class="btn btn-primary" @click="save">
            <i class="bi bi-save"></i> 儲存</button
          ><button
            v-if="!props.edit"
            type="button"
            class="btn btn-outline-secondary"
            @click="clear"
          >
            <i class="bi bi-eraser"></i> 清除</button
          ><button
            v-if="props.edit"
            type="button"
            class="btn btn-outline-secondary"
            @click="load"
          >
            <i class="bi bi-repeat"></i> 重新載入</button
          ><button
            v-if="props.edit && form.status !== 'INACTIVE'"
            type="button"
            class="btn btn-outline-danger"
            @click="confirmFire('確定停用此流程？', deactivate, form.oid)"
          >
            <i class="bi bi-slash-circle"></i> 停用
          </button>
        </div>
      </div>
    </div>
  </div>
  <div v-if="props.edit" class="card mt-4">
    <div class="card-header d-flex justify-content-between align-items-center">
      <span>BPMN 流程版本</span
      ><button
        v-if="
          form.status !== 'INACTIVE' &&
          !form.versions?.some((item: any) => item.versionStatus === 'DRAFT')
        "
        type="button"
        class="btn btn-sm btn-outline-primary"
        @click="createVersion"
      >
        <i class="bi bi-plus-circle"></i> 建立新版本
      </button>
    </div>
    <div class="card-body">
      <div class="d-flex flex-wrap gap-2 mb-3">
        <button
          v-for="version in form.versions"
          :key="version.oid"
          type="button"
          :class="[
            'btn btn-sm',
            selectedVersion?.oid === version.oid
              ? 'btn-primary'
              : 'btn-outline-secondary',
          ]"
          @click="requestOpenVersion(version)"
        >
          v{{ version.versionNo }}・{{ version.versionStatus }}
        </button>
      </div>
      <div
        v-if="selectedVersion"
        class="d-flex flex-wrap align-items-center gap-2 mb-3"
      >
        <button
          type="button"
          class="btn btn-sm btn-outline-secondary"
          :disabled="bundleBusy"
          @click="exportVersionBundle"
        >
          匯出完整版本
        </button>
        <button
          v-if="selectedVersion.versionStatus === 'DRAFT'"
          type="button"
          class="btn btn-sm btn-outline-secondary"
          :disabled="bundleBusy"
          @click="bundleFileInput?.click()"
        >
          匯入版本檔
        </button>
        <input
          ref="bundleFileInput"
          type="file"
          accept=".json,application/json"
          class="d-none"
          @change="importVersionBundle"
        />
        <span v-if="importedBundlePending" class="badge text-bg-warning"
          >已匯入，尚未儲存</span
        >
        <small class="text-secondary"
          >包含 BPMN、Groovy 腳本與簽核配置；表單及 Data Action
          仍引用既有版本。</small
        >
      </div>
      <div class="row g-3">
        <div class="col-lg-9">
          <div class="position-relative border rounded">
            <div ref="canvas" class="bpmn-canvas"></div>
            <div
              v-if="selectedVersion?.versionStatus !== 'DRAFT'"
              class="readonly-cover"
            >
              <span class="badge text-bg-secondary">已發布版本：僅供檢視</span>
            </div>
          </div>
        </div>
        <div class="col-lg-3">
          <div class="card h-100 task-property-panel">
            <div
              class="card-header d-flex flex-wrap align-items-center justify-content-between gap-2"
            >
              {{
                selectedFlow
                  ? "流程條件"
                  : selectedSystemTask
                    ? "System Task 屬性"
                    : "UserTask 節點屬性"
              }}
              <button
                type="button"
                class="btn btn-sm btn-outline-info"
                @click="openSelectedHelp"
              >
                配置說明
              </button>
            </div>
            <div class="card-body">
              <SequenceFlowConditionPanel
                v-if="selectedFlow"
                :key="selectedFlow.id"
                :element="selectedFlow"
                :modeler="modeler"
                :schema-content="conditionSchemaContent"
                :disabled="selectedVersion?.versionStatus !== 'DRAFT'"
              />
              <GroovyTaskPanel
                v-else-if="
                  selectedSystemTask?.businessObject?.taskType === 'GROOVY'
                "
                :key="`${selectedVersion?.oid}:${selectedSystemTask.id}`"
                :element="selectedSystemTask"
                :modeler="modeler"
                :schema-content="groovySchemaContent"
                :prepare-preview="prepareGroovyPreview"
                :disabled="selectedVersion?.versionStatus !== 'DRAFT'"
              />
              <DataActionTaskPanel
                v-else-if="selectedSystemTask?.businessObject?.taskType === 'DATA_ACTION'"
                :key="selectedSystemTask.id"
                :element="selectedSystemTask"
                :modeler="modeler"
                :tenant-id="form.tenantId"
                :disabled="selectedVersion?.versionStatus !== 'DRAFT'"
              />
              <div v-else-if="!selectedTask" class="text-muted">
                <template v-if="selectedElement">
                  目前選取「{{
                    selectedElement.businessObject?.$type ||
                    selectedElement.type ||
                    "未知節點"
                  }}」。請選取 UserTask 設定簽核人與表單、選取 Data Action Task
                  設定自動執行，或選取 Sequence Flow 設定分流條件。
                </template>
                <template v-else>
                  請在左側流程圖點選 UserTask、Data Action Task 或 Sequence
                  Flow。
                </template>
              </div>
              <template v-else>
                <div class="mb-3">
                  <label class="form-label">節點代碼</label>
                  <input
                    :value="selectedTask.id"
                    disabled
                    class="form-control"
                  />
                </div>
                <div class="mb-3">
                  <label class="form-label">節點名稱</label>
                  <input
                    :value="selectedTask.businessObject?.name || '未命名節點'"
                    disabled
                    class="form-control"
                  />
                </div>
                <div class="mb-2">
                  <label class="form-label">顯示表單</label>
                  <select
                    :value="selectedFormValue"
                    :disabled="selectedVersion?.versionStatus !== 'DRAFT'"
                    class="form-select"
                    @change="changeSelectedForm"
                  >
                    <option value="">請選擇已發布表單</option>
                    <option
                      v-for="item in publishedForms"
                      :key="`${item.formId}-${item.formVersionNo}`"
                      :value="`${item.formId}::${item.formVersionNo}`"
                    >
                      {{ item.label }}
                    </option>
                  </select>
                </div>
                <div class="form-text">
                  此表單會在使用者處理本節點時顯示。改選會取代原表單，不會新增第二張表單。
                </div>
                <div v-if="selectedTaskRule" class="mt-3">
                  <label class="form-check mb-2">
                    <input
                      v-model="selectedTaskStartForm"
                      type="checkbox"
                      class="form-check-input"
                      :disabled="selectedVersion?.versionStatus !== 'DRAFT'"
                    />
                    <span class="form-check-label">此表單可用於起單</span>
                  </label>
                  <div class="form-text mb-2">
                    流程綁定多張不同表單時，請勾選一張或多張起單用表單。
                  </div>
                  <label class="form-label">欄位權限 JSON</label>
                  <textarea
                    v-model="selectedTaskRule.fieldPolicy"
                    :disabled="selectedVersion?.versionStatus !== 'DRAFT'"
                    rows="4"
                    class="form-control font-monospace"
                    placeholder='{"default":"READ","fields":{"comment":"EDIT"}}'
                  ></textarea>
                  <div class="form-text">
                    權限僅接受 HIDDEN、READ、EDIT、NONE；未列出的欄位沿用
                    default。
                  </div>
                </div>
                <template v-if="selectedTaskPolicy">
                  <hr />
                  <div class="mb-3">
                    <label class="form-label">派送方式</label>
                    <select
                      v-model="selectedTaskPolicy.assignmentMode"
                      :disabled="selectedVersion?.versionStatus !== 'DRAFT'"
                      class="form-select"
                    >
                      <option value="ASSIGNEE">單一簽核人</option>
                      <option value="CANDIDATE">候選人承接</option>
                      <option value="ALL">全員會簽</option>
                      <option value="SEQUENTIAL">依序簽核</option>
                      <option value="APPLICANT_CORRECTION">申請人補件</option>
                    </select>
                  </div>
                  <div class="mb-3">
                    <label class="form-label">自簽政策</label>
                    <select
                      v-model="selectedTaskPolicy.selfApprovalPolicy"
                      :disabled="selectedVersion?.versionStatus !== 'DRAFT'"
                      class="form-select"
                    >
                      <option value="ALLOW">允許自簽</option>
                      <option value="SKIP_TO_NEXT">跳至下一位</option>
                      <option value="REQUIRE_ALTERNATE">必須找到替代人</option>
                      <option value="INCIDENT">建立指派異常</option>
                    </select>
                  </div>
                  <div class="mb-3">
                    <label class="form-label">重複簽核政策</label>
                    <select
                      v-model="selectedTaskPolicy.duplicatePolicy"
                      :disabled="selectedVersion?.versionStatus !== 'DRAFT'"
                      class="form-select"
                    >
                      <option value="KEEP_EACH_LEVEL">每一層都保留</option>
                      <option value="MERGE_CONSECUTIVE">合併連續重複</option>
                      <option value="SKIP_ALREADY_APPROVED">
                        略過已簽核人
                      </option>
                    </select>
                  </div>
                  <div class="mb-3">
                    <label class="form-label">意見必填</label>
                    <select
                      v-model="selectedTaskPolicy.commentRequired"
                      :disabled="selectedVersion?.versionStatus !== 'DRAFT'"
                      class="form-select"
                    >
                      <option value="NEVER">不要求</option>
                      <option value="ALWAYS">每次操作必填</option>
                      <option value="ON_REJECT_RETURN">駁回／退回時必填</option>
                    </select>
                  </div>
                  <div class="row g-2 mb-3">
                    <div class="col-6">
                      <label class="form-label">處理期限（小時）</label>
                      <input
                        v-model.number="selectedTaskPolicy.dueHours"
                        @change="adjustTaskReminder"
                        :disabled="selectedVersion?.versionStatus !== 'DRAFT'"
                        type="number"
                        min="1"
                        max="8760"
                        class="form-control"
                        placeholder="不設定期限"
                      />
                    </div>
                    <div class="col-6">
                      <label class="form-label">提前提醒（至少 1 小時）</label>
                      <input
                        v-model.number="selectedTaskPolicy.reminderBeforeHours"
                        :disabled="
                          selectedVersion?.versionStatus !== 'DRAFT' ||
                          Number(selectedTaskPolicy.dueHours || 0) <= 1
                        "
                        type="number"
                        min="1"
                        :max="
                          Math.max(
                            1,
                            Number(selectedTaskPolicy.dueHours || 1) - 1,
                          )
                        "
                        class="form-control"
                        placeholder="只在逾時時提醒"
                      />
                    </div>
                    <div class="form-text">
                      期限依 Task
                      建立時間以曆時小時計算；未設定期限時不執行提醒。
                    </div>
                  </div>
                  <div class="row g-2">
                    <div
                      v-for="action in [
                        ['allowReject', '允許駁回'],
                        ['allowReturn', '允許退回'],
                        ['allowTransfer', '允許轉派'],
                        ['allowAddSign', '允許循序加簽'],
                        ['allowParallelAddSign', '允許平行加簽'],
                      ]"
                      :key="action[0]"
                      class="col-6 form-check"
                    >
                      <input
                        :id="`${selectedTask.id}-${action[0]}`"
                        v-model="selectedTaskPolicy[action[0]]"
                        :disabled="selectedVersion?.versionStatus !== 'DRAFT'"
                        true-value="Y"
                        false-value="N"
                        type="checkbox"
                        class="form-check-input"
                      />
                      <label
                        :for="`${selectedTask.id}-${action[0]}`"
                        class="form-check-label"
                      >
                        {{ action[1] }}
                      </label>
                    </div>
                    <div
                      v-if="selectedTaskPolicy.allowParallelAddSign === 'Y'"
                      class="col-12 mt-2"
                    >
                      <label class="form-label">單批平行加簽人數上限</label>
                      <input
                        v-model.number="
                          selectedTaskPolicy.parallelAddSignMaxMembers
                        "
                        :disabled="selectedVersion?.versionStatus !== 'DRAFT'"
                        type="number"
                        min="1"
                        max="20"
                        class="form-control"
                      />
                      <div class="form-text">
                        第一版限制 1～20 人；所有人回覆前，原簽核人不能核決。
                      </div>
                    </div>
                  </div>
                </template>
                <template
                  v-if="
                    selectedAssignmentRule &&
                    selectedTaskPolicy?.assignmentMode !==
                      'APPLICANT_CORRECTION'
                  "
                >
                  <hr />
                  <h6>簽核人規則</h6>
                  <div class="mb-3">
                    <label class="form-label">解析方式</label>
                    <select
                      v-model="selectedAssignmentRule.resolverType"
                      :disabled="selectedVersion?.versionStatus !== 'DRAFT'"
                      class="form-select"
                    >
                      <option value="DIRECT_MANAGER">申請人的直屬主管</option>
                      <option value="INITIATOR_ORG_HEAD">
                        申請人所屬單位主管
                      </option>
                      <option value="PARENT_ORG_HEAD">上一層單位主管</option>
                      <option value="NEXT_HIGHER_LEVEL_HEAD">
                        下一個較高層級主管
                      </option>
                      <option value="ROOT_ORG_HEAD">最高層單位主管</option>
                      <option value="MANAGER_CHAIN">逐級直屬主管</option>
                      <option value="LEVEL_HEAD_CHAIN">逐級單位主管</option>
                      <option value="FIXED_ACCOUNT">指定帳號</option>
                      <option value="APPROVAL_GROUP">簽核群組</option>
                      <option value="TARGET_LEVEL_HEAD">指定層級主管</option>
                      <option value="ORG_TITLE">組織職稱</option>
                      <option value="ORG_DUTY">組織職務</option>
                      <option value="APPROVAL_AUTHORITY">簽核權限</option>
                      <option value="FORM_ACCOUNT_FIELD">表單選擇簽核人</option>
                      <option value="FORM_ACCOUNT_FIELD_MANAGER">
                        表單指定人員的直屬主管
                      </option>
                    </select>
                  </div>
                  <div
                    v-if="
                      selectedAssignmentRule.resolverType === 'FIXED_ACCOUNT'
                    "
                    class="mb-3"
                  >
                    <label class="form-label">指定帳號</label>
                    <select
                      v-model="selectedFixedAccounts"
                      multiple
                      :disabled="selectedVersion?.versionStatus !== 'DRAFT'"
                      class="form-select"
                      size="6"
                    >
                      <option
                        v-for="item in resolverAccounts"
                        :key="item.value"
                        :value="item.value"
                      >
                        {{ item.label }}
                      </option>
                    </select>
                    <div class="form-text">按住 Ctrl 可選擇多個帳號。</div>
                  </div>
                  <div
                    v-else-if="
                      selectedAssignmentRule.resolverType === 'APPROVAL_GROUP'
                    "
                    class="mb-3"
                  >
                    <label class="form-label">簽核群組</label>
                    <select
                      v-model="selectedApprovalGroup"
                      :disabled="selectedVersion?.versionStatus !== 'DRAFT'"
                      class="form-select"
                    >
                      <option value="">請選擇簽核群組</option>
                      <option
                        v-for="item in approvalGroups"
                        :key="item.value"
                        :value="item.value"
                      >
                        {{ item.label }}
                      </option>
                    </select>
                  </div>
                  <div
                    v-else-if="
                      selectedAssignmentRule.resolverType ===
                      'TARGET_LEVEL_HEAD'
                    "
                    class="mb-3"
                  >
                    <label class="form-label">目標簽核層級</label>
                    <select
                      v-model="selectedApprovalLevel"
                      :disabled="selectedVersion?.versionStatus !== 'DRAFT'"
                      class="form-select"
                    >
                      <option value="">請選擇簽核層級</option>
                      <option
                        v-for="item in approvalLevels"
                        :key="item.value"
                        :value="item.value"
                      >
                        {{ item.label }}
                      </option>
                    </select>
                    <label class="form-label mt-3">層級匹配模式</label>
                    <select
                      v-model="selectedLevelMatchMode"
                      :disabled="selectedVersion?.versionStatus !== 'DRAFT'"
                      class="form-select"
                    >
                      <option value="EXACT">精確層級</option>
                      <option value="EXACT_OR_HIGHER">
                        精確層級或第一位更高主管
                      </option>
                      <option value="UP_TO_LEVEL">
                        逐級簽到指定或更高層級
                      </option>
                    </select>
                    <div class="form-text">
                      「逐級簽到」會依直屬主管鏈回傳有序簽核人，建議搭配循序簽核。
                    </div>
                  </div>
                  <div
                    v-else-if="
                      selectedAssignmentRule.resolverType === 'ORG_TITLE'
                    "
                    class="mb-3"
                  >
                    <label class="form-label">組織職稱</label>
                    <select
                      v-model="selectedOrgTitle"
                      :disabled="selectedVersion?.versionStatus !== 'DRAFT'"
                      class="form-select"
                    >
                      <option value="">請選擇職稱</option>
                      <option
                        v-for="item in orgTitles"
                        :key="item.value"
                        :value="item.value"
                      >
                        {{ item.label }}
                      </option>
                    </select>
                    <div class="form-text">
                      解析申請人主要部門中具有此職稱的有效任職者。
                    </div>
                  </div>
                  <div
                    v-else-if="
                      selectedAssignmentRule.resolverType === 'ORG_DUTY'
                    "
                    class="mb-3"
                  >
                    <label class="form-label">組織職務</label>
                    <select
                      v-model="selectedOrgDuty"
                      :disabled="selectedVersion?.versionStatus !== 'DRAFT'"
                      class="form-select"
                    >
                      <option value="">請選擇職務</option>
                      <option
                        v-for="item in orgDuties"
                        :key="item.value"
                        :value="item.value"
                      >
                        {{ item.label }}
                      </option>
                    </select>
                    <div
                      v-if="!orgDuties.length"
                      class="form-text text-warning"
                    >
                      此 Tenant 尚未建立組織職務資料。
                    </div>
                  </div>
                  <div
                    v-else-if="
                      selectedAssignmentRule.resolverType ===
                      'APPROVAL_AUTHORITY'
                    "
                    class="mb-3"
                  >
                    <ApprovalAuthorityPanel
                      v-model="selectedApprovalAuthority"
                      :tenant-id="form.tenantId"
                      :process-def-id="form.processDefId"
                      :form-id="selectedTaskRule?.formId"
                      :schema-content="selectedPublishedForm?.schemaContent"
                      :disabled="selectedVersion?.versionStatus !== 'DRAFT'"
                      :accounts="resolverAccounts"
                      :groups="approvalGroups"
                      :levels="approvalLevels"
                      :titles="orgTitles"
                      :duties="orgDuties"
                    />
                  </div>
                  <div
                    v-else-if="
                      [
                        'FORM_ACCOUNT_FIELD',
                        'FORM_ACCOUNT_FIELD_MANAGER',
                      ].includes(selectedAssignmentRule.resolverType)
                    "
                    class="mb-3"
                  >
                    <label class="form-label">人員帳號欄位</label>
                    <select
                      v-model="selectedFormAccountField"
                      :disabled="selectedVersion?.versionStatus !== 'DRAFT'"
                      class="form-select"
                    >
                      <option value="">請選擇表單欄位</option>
                      <option
                        v-for="item in selectedFormFields"
                        :key="item.value"
                        :value="item.value"
                      >
                        {{ item.label }}
                      </option>
                    </select>
                    <div class="form-text">
                      欄位值可為單一帳號或帳號陣列；Runtime 會重新驗證
                      Tenant、有效員工與人數上限。
                    </div>
                  </div>
                  <div class="row g-2">
                    <div class="col-6">
                      <label class="form-label">最多結果數</label>
                      <input
                        v-model.number="selectedAssignmentRule.maxResults"
                        type="number"
                        min="1"
                        max="1000"
                        :disabled="selectedVersion?.versionStatus !== 'DRAFT'"
                        class="form-control"
                      />
                    </div>
                    <div class="col-6">
                      <label class="form-label">狀態</label>
                      <select
                        v-model="selectedAssignmentRule.status"
                        :disabled="selectedVersion?.versionStatus !== 'DRAFT'"
                        class="form-select"
                      >
                        <option value="ACTIVE">啟用</option>
                        <option value="INACTIVE">停用</option>
                      </select>
                    </div>
                  </div>
                </template>
                <div
                  v-if="!publishedForms.length"
                  class="alert alert-warning mt-3 mb-0"
                >
                  此 Tenant 尚無已發布表單，請先至 FM_PROG005D0001 建立並發布
                  Form。
                </div>
              </template>
            </div>
          </div>
        </div>
      </div>
      <div v-if="selectedVersion" class="card mt-3">
        <div
          class="card-header d-flex justify-content-between align-items-center"
        >
          <span>流程啟動規則</span>
          <button
            v-if="selectedVersion.versionStatus === 'DRAFT'"
            type="button"
            class="btn btn-sm btn-outline-primary"
            @click="addStartPolicy"
          >
            <i class="bi bi-plus-circle"></i> 新增規則
          </button>
        </div>
        <div class="card-body">
          <div class="form-text mb-2">
            至少需要一筆「允許」規則；拒絕規則優先於允許規則。
          </div>
          <div
            v-if="!selectedVersion.startPolicies?.length"
            class="alert alert-warning mb-0"
          >
            尚未設定啟動規則，此版本無法發佈。
          </div>
          <div v-else class="table-responsive">
            <table class="table table-sm align-middle mb-0">
              <thead>
                <tr>
                  <th>#</th>
                  <th>對象類型</th>
                  <th>對象</th>
                  <th>權限</th>
                  <th></th>
                </tr>
              </thead>
              <tbody>
                <tr
                  v-for="(policy, index) in selectedVersion.startPolicies"
                  :key="`${policy.policySeq}-${index}`"
                >
                  <td>{{ index + 1 }}</td>
                  <td>
                    <select
                      v-model="policy.subjectType"
                      class="form-select form-select-sm"
                      :disabled="selectedVersion.versionStatus !== 'DRAFT'"
                      @change="changeStartPolicyType(policy)"
                    >
                      <option value="ALL">全部使用者</option>
                      <option value="ACCOUNT">指定帳號</option>
                      <option value="APPROVAL_GROUP">簽核群組</option>
                      <option value="ORG_UNIT">組織單位 ID</option>
                    </select>
                  </td>
                  <td>
                    <span v-if="policy.subjectType === 'ALL'" class="text-muted"
                      >不需指定</span
                    >
                    <select
                      v-else-if="startPolicyOptions(policy.subjectType).length"
                      v-model="policy.subjectRefId"
                      class="form-select form-select-sm"
                      :disabled="selectedVersion.versionStatus !== 'DRAFT'"
                    >
                      <option value="">請選擇</option>
                      <option
                        v-for="option in startPolicyOptions(policy.subjectType)"
                        :key="option.value"
                        :value="option.value"
                      >
                        {{ option.label }}
                      </option>
                    </select>
                    <input
                      v-else
                      v-model.trim="policy.subjectRefId"
                      class="form-control form-control-sm"
                      placeholder="請輸入組織單位 ID"
                      :disabled="selectedVersion.versionStatus !== 'DRAFT'"
                    />
                  </td>
                  <td>
                    <select
                      v-model="policy.allowStart"
                      class="form-select form-select-sm"
                      :disabled="selectedVersion.versionStatus !== 'DRAFT'"
                    >
                      <option value="Y">允許</option>
                      <option value="N">拒絕</option>
                    </select>
                  </td>
                  <td class="text-end">
                    <button
                      v-if="selectedVersion.versionStatus === 'DRAFT'"
                      type="button"
                      class="btn btn-sm btn-outline-danger"
                      @click="removeStartPolicy(index)"
                    >
                      刪除
                    </button>
                  </td>
                </tr>
              </tbody>
            </table>
          </div>
        </div>
      </div>
      <div v-if="selectedVersion" class="mt-3 d-flex gap-2 align-items-center">
        <button
          v-if="selectedVersion.versionStatus === 'DRAFT'"
          type="button"
          class="btn btn-primary"
          @click="save"
        >
          <i class="bi bi-save"></i> 儲存草稿</button
        ><button
          v-if="selectedVersion.versionStatus === 'DRAFT' && form.status !== 'INACTIVE'"
          type="button"
          class="btn btn-success"
          @click="confirmPublish"
        >
          <i class="bi bi-cloud-upload"></i> 發布草稿</button
        ><small class="text-muted"
          >SHA-256：{{ selectedVersion.bpmnSha256 }}</small
        >
      </div>
      <div v-if="selectedVersion && publishError" class="alert alert-danger mt-3" role="alert">
        <strong>上次發布未通過</strong>
        <div style="white-space: pre-wrap">{{ publishError }}</div>
      </div>
      <div v-if="selectedVersion" class="card mt-3">
        <div class="card-header">Resolver 原始候選人預覽</div>
        <div class="card-body">
          <p v-if="selectedVersion.versionStatus === 'DRAFT'" class="small text-muted">
            發布時會使用下方帳號與表單資料檢查所有啟用中的指派規則。
            每條規則都須解析出簽核人。無需表單欄位時可填入 {}。
          </p>
          <div class="input-group mb-3">
            <span class="input-group-text">測試申請人帳號</span>
            <input
              v-model="previewAccount"
              class="form-control"
              placeholder="例如 tester"
              @keyup.enter="previewResolvers"
            />
            <button
              type="button"
              class="btn btn-outline-primary"
              @click="previewResolvers"
            >
              開始預覽
            </button>
          </div>
          <div class="mb-3">
            <label class="form-label">測試表單資料</label>
            <textarea
              v-model="previewFormData"
              rows="3"
              class="form-control"
              placeholder='例如 {"totalAmount": 100000, "category": "資訊設備"}'
            ></textarea>
          </div>
          <div class="alert alert-warning py-2 mb-3" role="note">
            預覽使用已儲存的簽核人規則，只顯示 Resolver 原始候選人；尚未套用自簽與重複簽核政策。
            正式派送可能略過候選人或建立指派異常，修改規則後請先儲存草稿再預覽。
          </div>
          <div v-if="resolverPreview.length" class="table-responsive">
            <table class="table table-sm align-middle mb-0">
              <thead>
                <tr>
                  <th>節點</th>
                  <th>Resolver</th>
                  <th>結果</th>
                  <th>原始候選人</th>
                  <th>說明</th>
                </tr>
              </thead>
              <tbody>
                <tr
                  v-for="item in resolverPreview"
                  :key="`${item.taskDefKey}-${item.ruleSeq}`"
                >
                  <td>{{ item.taskDefKey }}</td>
                  <td>{{ item.resolverType }}</td>
                  <td>
                    <span
                      class="badge"
                      :class="
                        item.resultStatus === 'RESOLVED'
                          ? 'text-bg-success'
                          : 'text-bg-warning'
                      "
                    >
                      {{ item.resultStatus }}</span
                    >
                  </td>
                  <td>
                    {{
                      (item.candidates || [])
                        .map(
                          (candidate: any) =>
                            `${candidate.displayName} (${candidate.account})`,
                        )
                        .join("、") || "—"
                    }}
                  </td>
                  <td>{{ item.message }}</td>
                </tr>
              </tbody>
            </table>
          </div>
        </div>
      </div>
    </div>
  </div>
</template>
<style scoped>
.bpmn-canvas {
  height: 620px;
  background: #fff;
}
.readonly-cover {
  position: absolute;
  inset: 0;
  background: rgba(248, 249, 250, 0.08);
  pointer-events: all;
}
.readonly-cover .badge {
  position: absolute;
  right: 1rem;
  top: 1rem;
}
.task-property-panel {
  min-height: 620px;
}
</style>
