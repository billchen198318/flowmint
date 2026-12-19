package org.qifu.fm.domain.workflow;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import org.apache.commons.lang3.StringUtils;
import org.qifu.base.exception.ServiceException;
import org.qifu.fm.domain.resolver.IFmAssignmentResolverService;
import org.qifu.fm.dto.command.FmProcessPublishCommand;
import org.qifu.fm.dto.view.FmResolverPreviewView;
import org.qifu.fm.entity.FmTaskAssignmentRule;
import org.qifu.fm.entity.FmTaskFormRule;
import org.qifu.fm.entity.FmTaskPolicy;

/** Validates that persisted task configuration matches the BPMN user tasks exactly. */
public class FmProcessPublishValidator {

    @FunctionalInterface
    public interface Check {
        void run() throws ServiceException;
    }

    /** Collect business errors while propagating unexpected failures. */
    public static void validateTogether(Check... checks) throws ServiceException {
        List<String> errors = new ArrayList<>();
        for (Check check : checks) {
            try {
                check.run();
            } catch (ServiceException failure) {
                errors.add(failure.getMessage());
            }
        }
        if (!errors.isEmpty()) {
            throw new ServiceException(String.join("\n", errors));
        }
    }

    public void validatePreview(FmProcessPublishCommand command,
            List<FmTaskAssignmentRule> rules, IFmAssignmentResolverService resolver)
            throws ServiceException {
        List<FmTaskAssignmentRule> active = rules.stream()
                .filter(rule -> "ACTIVE".equals(rule.getStatus())).toList();
        if (active.isEmpty()) {
            return;
        }
        if (StringUtils.isBlank(command.initiatorAccount()) || command.formData() == null) {
            throw new ServiceException("Resolver Preview：請輸入測試申請人帳號及表單 JSON 物件");
        }
        Map<String, Object> variables = Map.of("form", command.formData());
        List<String> errors = new ArrayList<>();
        for (FmTaskAssignmentRule rule : active) {
            String label = "Resolver Preview「" + rule.getTaskDefKey() + "」規則 "
                    + rule.getRuleSeq() + "：";
            try {
                FmResolverPreviewView preview = resolver.resolve(
                        rule, command.initiatorAccount().trim(), variables);
                if (!"RESOLVED".equals(preview.resultStatus())) {
                    errors.add(label + StringUtils.defaultIfBlank(preview.message(), "解析失敗"));
                } else if (preview.candidates() == null || preview.candidates().isEmpty()) {
                    errors.add(label + "沒有簽核候選人");
                }
            } catch (ServiceException failure) {
                errors.add(label + failure.getMessage());
            }
        }
        if (!errors.isEmpty()) {
            throw new ServiceException(String.join("\n", errors));
        }
    }

    public void validate(
            Set<String> taskKeys,
            Collection<FmTaskFormRule> formRules,
            Collection<FmTaskPolicy> policies,
            Collection<FmTaskAssignmentRule> assignmentRules) throws ServiceException {
        List<String> errors = new ArrayList<>();
        requireExactlyOne(errors, taskKeys, formRules, FmTaskFormRule::getTaskDefKey, "表單規則");
        requireExactlyOne(errors, taskKeys, policies, FmTaskPolicy::getTaskDefKey, "Task Policy");
        rejectUnknownTaskKeys(errors, taskKeys, assignmentRules,
                FmTaskAssignmentRule::getTaskDefKey, "指派規則");

        Map<String, FmTaskPolicy> policyByTask = new HashMap<>();
        for (FmTaskPolicy policy : policies) {
            policyByTask.put(policy.getTaskDefKey(), policy);
        }
        Set<String> tasksWithActiveAssignment = new HashSet<>();
        for (FmTaskAssignmentRule rule : assignmentRules) {
            if ("ACTIVE".equals(rule.getStatus())) {
                tasksWithActiveAssignment.add(rule.getTaskDefKey());
            }
        }
        for (String taskKey : taskKeys) {
            FmTaskPolicy policy = policyByTask.get(taskKey);
            if (policy != null && !"APPLICANT_CORRECTION".equals(policy.getAssignmentMode())
                    && !tasksWithActiveAssignment.contains(taskKey)) {
                errors.add(
                        "User Task「" + taskKey + "」至少需要一筆啟用中的指派規則");
            }
        }

        boolean allowsReturn = policies.stream()
                .anyMatch(policy -> "Y".equals(policy.getAllowReturn()));
        boolean hasCorrectionTask = policies.stream().anyMatch(policy ->
                "APPLICANT_CORRECTION".equals(policy.getAssignmentMode()));
        if (allowsReturn && !hasCorrectionTask) {
            errors.add(
                    "流程允許退回時，必須有一個 APPLICANT_CORRECTION 補件任務");
        }
        if (!errors.isEmpty()) {
            throw new ServiceException(String.join("\n", errors));
        }
    }

    private <T> void requireExactlyOne(
            List<String> errors,
            Set<String> taskKeys,
            Collection<T> values,
            Function<T, String> keyExtractor,
            String configurationName) {
        rejectUnknownTaskKeys(errors, taskKeys, values, keyExtractor, configurationName);
        Map<String, Integer> counts = new HashMap<>();
        for (T value : values) {
            counts.merge(keyExtractor.apply(value), 1, Integer::sum);
        }
        for (String taskKey : taskKeys) {
            int count = counts.getOrDefault(taskKey, 0);
            if (count != 1) {
                errors.add("User Task「" + taskKey + "」必須恰有一筆"
                        + configurationName + "，目前為 " + count + " 筆");
            }
        }
    }

    private <T> void rejectUnknownTaskKeys(
            List<String> errors,
            Set<String> taskKeys,
            Collection<T> values,
            Function<T, String> keyExtractor,
            String configurationName) {
        Set<String> unknown = new java.util.TreeSet<>();
        for (T value : values) {
            String taskKey = keyExtractor.apply(value);
            if (!taskKeys.contains(taskKey)) {
                unknown.add(String.valueOf(taskKey));
            }
        }
        if (!unknown.isEmpty()) {
            errors.add(configurationName + "包含 BPMN 不存在的 User Task："
                    + String.join(", ", unknown));
        }
    }
}
