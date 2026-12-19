package org.qifu.fm.logic;

import java.util.List;

import org.qifu.base.exception.ServiceException;
import org.qifu.base.model.DefaultResult;
import org.qifu.fm.dto.command.FmProcessDefCommand;
import org.qifu.fm.dto.command.FmProcessCategoryCommand;
import org.qifu.fm.dto.command.FmProcessVersionCommand;
import org.qifu.fm.dto.command.FmProcessPublishCommand;
import org.qifu.fm.dto.command.FmResolverPreviewCommand;
import org.qifu.fm.dto.view.FmOptionView;
import org.qifu.fm.dto.view.FmProcessCategoryView;
import org.qifu.fm.dto.view.FmPublishedFormOptionView;
import org.qifu.fm.dto.view.FmProcessDefView;
import org.qifu.fm.dto.view.FmResolverPreviewView;
import org.qifu.fm.entity.FmProcessDef;

public interface IFmProcessDefLogicService {

    DefaultResult<FmProcessDefView> create(FmProcessDefCommand command) throws ServiceException;

    DefaultResult<FmProcessDefView> load(String oid, String message) throws ServiceException;

    DefaultResult<FmProcessDefView> update(FmProcessDefCommand command) throws ServiceException;

    DefaultResult<FmProcessDefView> deactivate(String oid) throws ServiceException;

    DefaultResult<FmProcessDefView> saveDraft(FmProcessVersionCommand command)
            throws ServiceException;

    DefaultResult<FmProcessDefView> createVersion(String processDefOid) throws ServiceException;

    DefaultResult<FmProcessDefView> publish(FmProcessPublishCommand command) throws ServiceException;

    DefaultResult<List<FmOptionView>> tenantOptions() throws ServiceException;
    DefaultResult<List<FmProcessCategoryView>> categoryOptions(String tenantId)
            throws ServiceException;
    DefaultResult<List<FmProcessCategoryView>> categoryList(String tenantId)
            throws ServiceException;
    DefaultResult<List<FmProcessCategoryView>> saveCategory(
            FmProcessCategoryCommand command) throws ServiceException;
    DefaultResult<List<FmProcessCategoryView>> deactivateCategory(String oid)
            throws ServiceException;
    DefaultResult<List<FmPublishedFormOptionView>> publishedFormOptions(String tenantId) throws ServiceException;

    DefaultResult<List<FmResolverPreviewView>> resolverPreview(FmResolverPreviewCommand command)
            throws ServiceException;

    DefaultResult<List<FmOptionView>> resolverAccountOptions(String tenantId)
            throws ServiceException;

    DefaultResult<List<FmOptionView>> approvalGroupOptions(String tenantId)
            throws ServiceException;

    DefaultResult<List<FmOptionView>> approvalLevelOptions(String tenantId)
            throws ServiceException;

    DefaultResult<List<FmOptionView>> orgTitleOptions(String tenantId) throws ServiceException;

    DefaultResult<List<FmOptionView>> orgDutyOptions(String tenantId) throws ServiceException;

    DefaultResult<List<FmOptionView>> orgUnitOptions(String tenantId) throws ServiceException;

    FmProcessDefView view(FmProcessDef processDef) throws ServiceException;
}
