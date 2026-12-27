package org.qifu.fm.service;

import org.qifu.base.service.IBaseService;
import org.qifu.fm.entity.FmFormDef;

public interface IFmFormDefService extends IBaseService<FmFormDef, String> {
    FmFormDef selectForUpdate(String oid);
}
