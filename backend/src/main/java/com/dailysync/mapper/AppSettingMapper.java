package com.dailysync.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.dailysync.entity.AppSetting;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface AppSettingMapper extends BaseMapper<AppSetting> {
}
