import { toast } from "vue3-toastify";
import { escapeQifuHtmlMsg } from "@/components/BaseHelper";
import {
  buildDataActionRequest,
  setFormDataPath,
  useFormDataAction,
  validateDataActionTargets,
} from "@/composables/useFormDataAction";
import type { FormDataActionUiSchema } from "@/types/formDataAction";

interface FormioRuntime {
  on: (event: string, handler: (...args: unknown[]) => void) => void;
  off?: (event: string, handler: (...args: unknown[]) => void) => void;
  submission?: { data?: Record<string, unknown>; [key: string]: unknown };
  setSubmission?: (submission: Record<string, unknown>) => Promise<unknown>;
  redraw?: () => Promise<unknown> | unknown;
}

type LifecycleRunner = (
  lifecycle: "onDataActionSuccess" | "onDataActionError",
  additions?: Record<string, unknown>,
) => Promise<unknown>;

export const useFormioDataActionBridge = () => {
  const { execute, applyResponse } = useFormDataAction();

  const attach = (
    formio: FormioRuntime,
    tenantId: string,
    uiSchema: FormDataActionUiSchema,
    runLifecycle?: LifecycleRunner,
  ) => {
    let disposed = false;
    const generation = Symbol("formio-data-action-bridge");
    let activeGeneration: symbol | null = generation;
    const isActive = () => !disposed && activeGeneration === generation;
    const detachCallbacks: Array<() => void> = [];
    const inFlight = new Set<string>();
    const unresolved = new Set<string>();
    const bindings = uiSchema.dataActions || [];
    const bindingIdCounts = bindings.reduce<Map<string, number>>(
      (counts, binding) => {
        const bindingId = binding.bindingId?.trim();
        if (bindingId) counts.set(bindingId, (counts.get(bindingId) || 0) + 1);
        return counts;
      },
      new Map(),
    );

    for (const [bindingIndex, binding] of bindings.entries()) {
      if (!binding.event || !binding.actionCode) continue;
      const configuredBindingId = binding.bindingId?.trim();
      const runtimeBindingId =
        configuredBindingId && bindingIdCounts.get(configuredBindingId) === 1
          ? configuredBindingId
          : `legacy-${bindingIndex}-${binding.event}-${binding.actionCode}`;
      let queuedRequest: string | undefined;
      const mapsFields = Object.keys(binding.responseMapping || {}).length > 0;
      const currentRequest = () => JSON.stringify(buildDataActionRequest(
        binding.requestMapping, formio.submission?.data || {},
      ));
      const handler = async (): Promise<void> => {
        if (!isActive()) return;
        if (inFlight.has(runtimeBindingId)) {
          if (mapsFields) queuedRequest = currentRequest();
          return;
        }
        inFlight.add(runtimeBindingId);
        if (mapsFields) unresolved.add(runtimeBindingId);
        let submissionData = formio.submission?.data || {};
        let requestKey: string | undefined;
        queuedRequest = undefined;
        const stale = () => mapsFields && currentRequest() !== requestKey;
        try {
          try {
            validateDataActionTargets(binding);
          } catch (error) {
            toast.error(
              escapeQifuHtmlMsg(
                error instanceof Error ? error.message : "Data Action target 設定錯誤",
              ),
            );
            return;
          }
          let request: Record<string, unknown>;
          try {
            requestKey = currentRequest();
            request = JSON.parse(requestKey);
          } catch (error) {
            toast.error(
              escapeQifuHtmlMsg(
                error instanceof Error
                  ? error.message
                  : "Data Action request mapping 設定錯誤",
              ),
            );
            return;
          }
          if (binding.statusTarget) {
            setFormDataPath(submissionData, binding.statusTarget, "RUNNING");
          }
          if (binding.errorTarget) {
            setFormDataPath(submissionData, binding.errorTarget, "");
          }
          try {
            if (!isActive()) return;
            await refreshSubmission(formio, submissionData);
          } catch {
            toast.warning("Data Action 執行中，但畫面狀態更新失敗");
          }

          let applyingResponse = false;
          let execution: Awaited<ReturnType<typeof execute>>;
          try {
            if (!isActive() || stale()) return;
            execution = await execute(binding, {
              tenantId,
              submissionData,
              requestData: request,
            });
            if (!isActive() || stale()) return;
            submissionData = formio.submission?.data || submissionData;
            applyingResponse = true;
            applyResponse(binding, execution, submissionData);
            if (binding.statusTarget) {
              setFormDataPath(submissionData, binding.statusTarget, "SUCCESS");
            }
            await refreshSubmission(formio, submissionData);
            unresolved.delete(runtimeBindingId);
          } catch (error: unknown) {
            if (!isActive()) return;
            if (!applyingResponse && stale()) return;
            submissionData = formio.submission?.data || submissionData;
            const message = applyingResponse
              ? `Data Action 回填失敗：${error instanceof Error ? error.message : "未知錯誤"}`
              : error instanceof Error ? error.message : "Data Action 執行失敗";
            if (binding.statusTarget) {
              setFormDataPath(submissionData, binding.statusTarget, "ERROR");
            }
            if (binding.errorTarget) {
              setFormDataPath(submissionData, binding.errorTarget, message);
            }
            try {
              await refreshSubmission(formio, submissionData);
              if (!isActive()) return;
            } catch {
              toast.warning("Data Action 失敗，且畫面狀態更新失敗");
            }
            try {
              await runLifecycle?.("onDataActionError", {
                actionCode: binding.actionCode,
                request,
                actionVersion: binding.actionVersion,
                error,
                bindingId: runtimeBindingId,
              });
            } catch {
              // Preserve the original Data Action error shown below.
            }
            if (isActive()) toast.error(escapeQifuHtmlMsg(message));
            return;
          }

          if (!isActive()) return;
          try {
            await runLifecycle?.("onDataActionSuccess", {
              actionCode: binding.actionCode,
              request,
              actionVersion: binding.actionVersion,
              response: execution.data,
              bindingId: runtimeBindingId,
            });
          } catch (hookError) {
            toast.warning(
              `Data Action ${binding.actionCode} 已執行成功，但成功後處理失敗：${
                hookError instanceof Error ? hookError.message : "未知錯誤"
              }`,
            );
          }
          if (isActive()) toast.success(`${binding.actionCode} 執行成功`);
        } finally {
          inFlight.delete(runtimeBindingId);
          // Only repeat a user-triggered lookup when its mapped input changed.
          if (isActive() && requestKey !== undefined && stale()) {
            if (queuedRequest === currentRequest()) {
              await handler();
            } else if (unresolved.has(runtimeBindingId)) {
              const data = formio.submission?.data || {};
              const message = "連動輸入已變更，請重新執行連動";
              if (binding.statusTarget) setFormDataPath(data, binding.statusTarget, "ERROR");
              if (binding.errorTarget) setFormDataPath(data, binding.errorTarget, message);
              toast.warning(message);
            }
          }
        }
      };
      formio.on(binding.event, handler);
      detachCallbacks.push(() => formio.off?.(binding.event, handler));
    }

    const detach = () => {
      if (disposed) return;
      disposed = true;
      activeGeneration = null;
      detachCallbacks.forEach((detach) => detach());
      inFlight.clear();
    };
    const canSubmit = () => {
      if (!isActive()) return false;
      if (inFlight.size) toast.warning("欄位連動中，請稍後再送出");
      else if (unresolved.size) toast.warning("欄位連動未完成，請重新執行連動後再送出");
      else return true;
      return false;
    };
    return Object.assign(detach, { canSubmit });
  };

  return { attach };
};

const refreshSubmission = async (
  formio: FormioRuntime,
  data: Record<string, unknown>,
) => {
  const submission = { ...(formio.submission || {}), data };
  formio.submission = submission;
  if (formio.setSubmission) await formio.setSubmission(submission);
  else await formio.redraw?.();
};
