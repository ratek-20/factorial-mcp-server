package com.mcp.factorialmcpserver.model.timeoff;

import com.fasterxml.jackson.annotation.JsonProperty;

public record Leave(
        String id,
        @JsonProperty("employee_id") String employeeId,
        @JsonProperty("start_on") String startOn,
        @JsonProperty("finish_on") String finishOn,
        Boolean approved,
        @JsonProperty("employee_full_name") String employeeFullName,
        @JsonProperty("half_day") String halfDay
) {}
