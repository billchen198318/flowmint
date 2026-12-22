type FieldAccess = "HIDDEN" | "READ" | "EDIT" | "NONE";

interface FieldPolicy {
  default?: FieldAccess;
  fields?: Record<string, FieldAccess>;
}

const layoutTypes = new Set(["columns", "fieldset", "panel", "table", "tabs", "well"]);

const normalize = (value: unknown): FieldAccess => {
  const access = String(value || "READ").toUpperCase();
  return ["HIDDEN", "READ", "EDIT", "NONE"].includes(access)
    ? (access as FieldAccess)
    : "READ";
};

export const applyTaskFieldPolicy = (schema: any, content?: string) => {
  let policy: FieldPolicy = { default: "READ", fields: {} };
  try {
    policy = JSON.parse(content || "{}") as FieldPolicy;
  } catch {
    policy = { default: "READ", fields: {} };
  }
  const defaultAccess = normalize(policy.default);
  const fields = policy.fields || {};
  const visit = (components: any[] = [], gridPrefix = ""): boolean => {
    if (!Array.isArray(components)) return false;
    let editable = false;
    for (const component of components) {
      const fieldPath = gridPrefix && component.key
        ? `${gridPrefix}.${component.key}`
        : component.key;
      const nestedGridPrefix = component.key
        && ["datagrid", "editgrid"].includes(component.type)
        ? `${fieldPath}[]`
        : gridPrefix;
      const hasEditableGridChild = nestedGridPrefix !== gridPrefix
        && Object.entries(fields).some(([path, access]) =>
          path.startsWith(`${nestedGridPrefix}.`) && normalize(access) === "EDIT");
      const access = normalize(
        fields[fieldPath] || (hasEditableGridChild ? "EDIT" : defaultAccess),
      );
      let editableChild = visit(component.components, nestedGridPrefix);
      if (Array.isArray(component.columns)) {
        for (const column of component.columns) {
          if (visit(column.components, gridPrefix)) editableChild = true;
        }
      }
      if (Array.isArray(component.rows)) {
        for (const row of component.rows) {
          if (!Array.isArray(row)) continue;
          for (const cell of row) {
            if (visit(cell.components, gridPrefix)) editableChild = true;
          }
        }
      }
      // Form.io propagates a disabled layout to every descendant, including EDIT fields.
      const layout = layoutTypes.has(component.type);
      if (component.key) {
        const allowChild = layout && editableChild && access === "READ" && !Object.hasOwn(fields, fieldPath);
        component.hidden = access === "HIDDEN" || access === "NONE";
        component.disabled = access !== "EDIT" && !allowChild;
      }
      if (!component.hidden && !component.disabled && (layout ? editableChild : access === "EDIT")) {
        editable = true;
      }
    }
    return editable;
  };
  visit(schema?.components);
  return schema;
};
