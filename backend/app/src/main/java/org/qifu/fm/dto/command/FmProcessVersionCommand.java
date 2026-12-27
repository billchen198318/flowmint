package org.qifu.fm.dto.command;
import java.util.List;

public record FmProcessVersionCommand(
        String oid,
        String bpmnXml,
        List<FmTaskFormRuleCommand> taskForms,
        List<FmTaskPolicyCommand> taskPolicies,
        List<FmTaskAssignmentRuleCommand> assignmentRules,
        List<FmProcessStartPolicyCommand> startPolicies,
        List<FmGroovyBindingCommand> groovyBindings,
        Integer expectedLockVersion,
        FmProcessDefCommand master) {
}
