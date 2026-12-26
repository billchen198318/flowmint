package org.qifu.fm.mapper;

import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.qifu.base.mapper.IBaseMapper;
import org.qifu.fm.entity.FmTaskAction;

@Mapper
public interface FmTaskActionMapper extends IBaseMapper<FmTaskAction, String> {
	List<String> approvedLeavePrincipals(@Param("tenantId") String tenantId,
			@Param("instanceId") String instanceId, @Param("actionIds") List<String> actionIds);

}
