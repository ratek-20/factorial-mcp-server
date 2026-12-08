package com.mcp.factorialmcpserver.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.mcp.factorialmcpserver.service.api.authorization.AuthManager;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.io.PrintStream;
import java.time.Duration;
import java.util.Map;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@SpringBootTest(properties = {
        "OAUTH2_APPLICATION_ID=dummy-id",
        "OAUTH2_APPLICATION_SECRET=dummy-secret"
})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class McpIntegrationTest {

    /*
    @DirtiesContext indicates that the application context should be closed and removed from the cache
    after the test class has finished.
    This is important because the test modifies System.in and System.out globally.
     */

    static WireMockServer wireMockServer;

    private static PipedOutputStream clientToServer;
    private static PipedInputStream serverStdin;

    private static PipedOutputStream serverToClient;
    private static PipedInputStream clientStdout;


    /*
    Replaces a bean with a mock in the spring application context.
    Mocked to avoid dealing with real OAuth2 flows during the test, this test is focused on the mcp communication.
     */
    @MockitoBean
    private AuthManager authManager;

    /*
    Allows adding properties to the Spring Environment dynamically.
    It is executed very early in the Spring Boot lifecycle, before the ApplicationContext
    is fully refreshed and before any beans are instantiated.
     */
    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) throws Exception {
        wireMockServer = new WireMockServer(0);
        wireMockServer.start();

        /*
        Establish a piped stream chain to simulate STDIO communication.
        What is written to clientToServer can be read from serverStdin,
        and what the server writes to serverToClient can be read from clientStdout.
         */
        clientToServer = new PipedOutputStream();
        serverStdin = new PipedInputStream(clientToServer);

        serverToClient = new PipedOutputStream();
        clientStdout = new PipedInputStream(serverToClient);

        // Hijack System.in and System.out to redirect server communication through the pipes.
        System.setIn(serverStdin);
        System.setOut(new PrintStream(serverToClient, true));

        /*
        Override the remote API URL properties to point to the local WireMock server.
        This ensures that HTTP calls made by the application are intercepted by the mock.
         */
        registry.add("factorial-api.base-url", () -> "http://localhost:" + wireMockServer.port() + "/api/");
    }

    @AfterAll
    static void afterAll() throws Exception {
        wireMockServer.stop();
        clientToServer.close();
        serverStdin.close();
        serverToClient.close();
        clientStdout.close();
    }

    @Test
    void itShouldPassOpaqueFactorialIdsThroughMcpTools() throws Exception {
        when(authManager.getValidAccessToken()).thenReturn("fake-token");

        String employeeId = "employee_18446744073709551616";
        String leaveId = "leave_42";
        String leaveTypeId = "type_36";
        String api = "/api/2026-07-01/resources";
        String leaves = api + "/timeoff/leaves";
        String credentials = api + "/api_public/credentials";
        String employeeQuery = "employee_ids[]";

        wireMockServer.stubFor(get(urlEqualTo(credentials))
                .willReturn(okJson("""
                        {"data":[{"full_name":"Alice","employee_id":"%s"}],"meta":{}}
                        """.formatted(employeeId))));
        wireMockServer.stubFor(get(urlPathEqualTo(api + "/employees/employees"))
                .withQueryParam("full_text_name", equalTo("Alice"))
                .willReturn(okJson("""
                        {"data":[{"full_name":"Alice","id":"%s"}],"meta":{}}
                        """.formatted(employeeId))));
        wireMockServer.stubFor(get(urlPathEqualTo(api + "/timeoff/allowance_stats"))
                .withQueryParam(employeeQuery, equalTo(employeeId))
                .willReturn(okJson("""
                        {"data":[{"available_days":"12.5"}],"meta":{}}
                        """)));
        wireMockServer.stubFor(get(urlEqualTo(api + "/timeoff/leave_types"))
                .willReturn(okJson("""
                        {"data":[{"id":"%s","name":"Vacation"}],"meta":{}}
                        """.formatted(leaveTypeId))));
        wireMockServer.stubFor(get(urlPathEqualTo(leaves))
                .withQueryParam(employeeQuery, equalTo(employeeId))
                .withQueryParam("include_deleted_leaves", equalTo("false"))
                .willReturn(okJson("""
                        {"data":[{"id":"%s","employee_id":"%s","approved":false}],"meta":{}}
                        """.formatted(leaveId, employeeId))));
        wireMockServer.stubFor(post(urlEqualTo(leaves))
                .withRequestBody(equalToJson("""
                        {"employee_id":"%s","leave_type_id":"%s","start_on":"2027-01-20",
                         "finish_on":"2027-01-21","half_day":"beggining_of_day"}
                        """.formatted(employeeId, leaveTypeId)))
                .willReturn(aResponse().withStatus(201)));
        wireMockServer.stubFor(post(urlEqualTo(leaves + "/approve"))
                .withRequestBody(equalToJson("""
                        {"id":"%s"}
                        """.formatted(leaveId)))
                .willReturn(ok()));
        wireMockServer.stubFor(put(urlEqualTo(leaves + "/" + leaveId))
                .withRequestBody(equalToJson("""
                        {"id":"%s","leave_type_id":"%s","start_on":"2027-01-22",
                         "finish_on":"2027-01-23","half_day":"end_of_day"}
                        """.formatted(leaveId, leaveTypeId)))
                .willReturn(ok()));
        wireMockServer.stubFor(delete(urlEqualTo(leaves + "/" + leaveId))
                .willReturn(ok()));

        try (var client = new McpClient(clientStdout, clientToServer, Duration.ofSeconds(5))) {
            client.initialize();

            JsonNode tools = client.listTools().path("result").path("tools");
            for (JsonNode tool : tools) {
                if (tool.path("name").asText().equals("request_time_off")) {
                    JsonNode input = tool.path("inputSchema").path("properties");
                    assertThat(input.path("employeeId").path("type").asText()).isEqualTo("string");
                    assertThat(input.path("leaveTypeId").path("type").asText()).isEqualTo("string");
                }
            }
            assertThat(tools.toString()).contains("request_time_off");

            assertThat(client.callTool("get_current_employee").toString()).contains("Alice", employeeId);
            assertThat(client.callTool("get_employee", Map.of("fullName", "Alice")).toString()).contains(employeeId);
            assertThat(client.callTool("get_available_vacation_days", Map.of("employeeId", employeeId)).toString())
                    .contains("12.5");
            assertThat(client.callTool("get_leave_types").toString()).contains(leaveTypeId);
            assertThat(client.callTool("read_time_offs", Map.of("employeeId", employeeId)).toString())
                    .contains(leaveId, employeeId);
            client.callTool("request_time_off", Map.of("employeeId", employeeId, "leaveTypeId", leaveTypeId,
                    "startOn", "2027-01-20", "finishOn", "2027-01-21", "halfDay", "MORNING"));
            client.callTool("approve_time_off", Map.of("leaveId", leaveId));
            client.callTool("update_time_off", Map.of("leaveId", leaveId, "leaveTypeId", leaveTypeId,
                    "newStartOn", "2027-01-22", "newFinishOn", "2027-01-23", "halfDay", "AFTERNOON"));
            client.callTool("delete_time_off", Map.of("leaveId", leaveId));
        }

        wireMockServer.verify(1, getRequestedFor(urlEqualTo(credentials)));
        wireMockServer.verify(1, postRequestedFor(urlEqualTo(leaves)));
        wireMockServer.verify(1, postRequestedFor(urlEqualTo(leaves + "/approve")));
        wireMockServer.verify(1, putRequestedFor(urlEqualTo(leaves + "/" + leaveId)));
        wireMockServer.verify(1, deleteRequestedFor(urlEqualTo(leaves + "/" + leaveId)));
    }
}
