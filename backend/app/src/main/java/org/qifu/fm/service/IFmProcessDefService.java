package org.qifu.fm.service;

import org.qifu.base.service.IBaseService;
import org.qifu.fm.entity.FmProcessDef;

public interface IFmProcessDefService extends IBaseService<FmProcessDef, String> {
    FmProcessDef selectForUpdate(String oid);
}
