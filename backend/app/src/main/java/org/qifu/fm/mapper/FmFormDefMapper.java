package org.qifu.fm.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.qifu.base.mapper.IBaseMapper;
import org.qifu.fm.entity.FmFormDef;

@Mapper
public interface FmFormDefMapper extends IBaseMapper<FmFormDef, String> {
    FmFormDef selectForUpdate(String oid);
}
