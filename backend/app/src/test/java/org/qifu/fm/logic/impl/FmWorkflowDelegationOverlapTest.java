package org.qifu.fm.logic.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.qifu.fm.logic.impl.FmWorkflowDelegationLogicServiceImpl.selfApprovalFlag;

import java.util.Date;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.qifu.base.exception.ServiceException;
import org.qifu.fm.dto.command.FmWorkflowDelegationCommand;
import org.qifu.fm.mapper.FmWorkflowDelegationMapper;

class FmWorkflowDelegationOverlapTest {
	@Test
	void newGrantsDefaultToProhibitedAndUpdatesPreserveExplicitChoices() throws Exception {
		var row = new org.qifu.fm.entity.FmWorkflowDelegation();
		assertEquals("Y", selfApprovalFlag(row, "LEAVE_ALL", null));
		assertEquals("N", selfApprovalFlag(row, "LEAVE_ALL", "N"));
		assertEquals("N", selfApprovalFlag(row, "ALL", "Y"));
		row.setScopeType("ALL");
		row.setProhibitSelfApproval("N");
		assertEquals("Y", selfApprovalFlag(row, "LEAVE_PROCESS", null));
		row.setScopeType("LEAVE_PROCESS");
		assertEquals("N", selfApprovalFlag(row, "LEAVE_ALL", null));
		assertThrows(ServiceException.class, () -> selfApprovalFlag(row, "LEAVE_ALL", "X"));
	}


	@Test
	void locksTenantBeforeCheckingCurrentOverlappingRows() throws ServiceException {
		FmWorkflowDelegationMapper mapper = mock(FmWorkflowDelegationMapper.class);
		FmWorkflowDelegationLogicServiceImpl logic = new FmWorkflowDelegationLogicServiceImpl(
				null, null, null, null, null, null, null, mapper);
		FmWorkflowDelegationCommand command = new FmWorkflowDelegationCommand(
				null, "tenant", "principal", "delegate", "ALL", null,
				"N", null, "ACTIVE", new Date(10), new Date(20), "reason");
		when(mapper.lockTenantForWrite("tenant")).thenReturn("tenant");
		when(mapper.selectOverlappingActiveForUpdate("tenant", "principal", "ALL",
				null, command.effectiveFrom(), command.effectiveTo(), null))
				.thenReturn(List.of("existing"));

		assertThrows(ServiceException.class, () -> logic.validateOverlap(command, null));
		InOrder order = inOrder(mapper);
		order.verify(mapper).lockTenantForWrite("tenant");
		order.verify(mapper).selectOverlappingActiveForUpdate("tenant", "principal", "ALL",
				null, command.effectiveFrom(), command.effectiveTo(), null);
	}
}
