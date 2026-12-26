package org.qifu.fm.service;

import java.util.List;

import org.qifu.base.service.IBaseService;
import org.qifu.fm.entity.FmTaskAction;

public interface IFmTaskActionService extends IBaseService<FmTaskAction, String> {
	List<String> approvedLeavePrincipals(String tenantId, String instanceId, List<String> actionIds);

}
