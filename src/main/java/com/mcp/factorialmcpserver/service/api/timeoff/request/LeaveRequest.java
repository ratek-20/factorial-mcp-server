package com.mcp.factorialmcpserver.service.api.timeoff.request;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.mcp.factorialmcpserver.model.timeoff.HalfDay;

public record LeaveRequest(
    @JsonProperty("employee_id") String employeeId,
    @JsonProperty("start_on") String startOn,
    @JsonProperty("finish_on") String finishOn,
    @JsonProperty("leave_type_id") String leaveTypeId,
    @JsonProperty("half_day") HalfDay halfDay
) {}
