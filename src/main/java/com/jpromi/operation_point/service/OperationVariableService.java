package com.jpromi.operation_point.service;

import com.jpromi.operation_point.entity.Operation;
import com.jpromi.operation_point.enums.AlarmCategory;

import java.time.OffsetDateTime;

public interface OperationVariableService {
    OffsetDateTime getTimeFromDateAndTime(String date, String time);
    String getAlarmType(String alarmType);
    Long getAlarmLevel(String code);
    AlarmCategory getAlarmCategory(Operation operation);
    String getAlarmLevelAddition(String alarmType);
    String getAlarmOrganizationTyrol(String alarm);
    String getAlarmOutOrderTyrol(String alarm);
    String getAlarmCategoryTyrol(String alarm);
    OffsetDateTime getFromAnonymousTime(String datetime);
    String getFederalState(String federalState);
    String getFederalStateId(String federalState);
}
