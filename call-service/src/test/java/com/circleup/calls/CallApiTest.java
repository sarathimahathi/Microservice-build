package com.circleup.calls;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.*;
import org.junit.jupiter.api.*;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;

import static org.junit.jupiter.api.Assertions.*;

class CallApiTest {
    private static ServletWebServerApplicationContext server;
    private static String base;
    private final HttpClient client = HttpClient.newHttpClient();
    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeAll
    static void start() {
        server = (ServletWebServerApplicationContext)
                SpringApplication.run(CallApplication.class, "--server.port=0");
        base = "http://127.0.0.1:" + server.getWebServer().getPort() + "/api/v1";
    }

    @AfterAll
    static void stop() {
        if (server != null) server.close();
    }

    private JsonNode request(String method, String path, int user, String body, int status) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(base + path))
                .header("Content-Type", "application/json")
                .header("X-User-Id", String.valueOf(user))
                .method(method, HttpRequest.BodyPublishers.ofString(body)).build();
        var response = client.send(request, HttpResponse.BodyHandlers.ofString());
        assertEquals(status, response.statusCode(), response.body());
        return mapper.readTree(response.body());
    }

    private String startCall(int group) throws Exception {
        var call = request("POST", "/groups/" + group + "/calls", 1, "{\"type\":\"AUDIO\"}", 201);
        assertTrue(call.required("active").asBoolean());
        return "/calls/" + call.required("id").asText();
    }

    @Test
    void hostAndGuest() throws Exception {
        String path = startCall(10);
        request("POST", path + "/join", 2, "", 200);
        request("PATCH", path + "/mute", 2, "{\"muted\":true}", 200);
        var retry = request("POST", path + "/join", 2, "", 200);
        assertTrue(retry.required("mutedByUser").required("2").asBoolean());
        request("POST", path + "/end", 2, "", 403);
        request("POST", path + "/leave", 2, "", 200);
        request("POST", path + "/end", 1, "", 200);
        assertFalse(request("GET", path, 1, "", 200).required("active").asBoolean());
        request("POST", path + "/join", 2, "", 409);
    }

    @Test
    void lastPersonLeavingFreesGroup() throws Exception {
        String path = startCall(20);
        request("POST", "/groups/20/calls", 2, "{\"type\":\"VIDEO\"}", 409);
        request("POST", path + "/leave", 1, "", 200);
        request("POST", "/groups/20/calls", 2, "{\"type\":\"VIDEO\"}", 201);
    }

    @Test
    void roomLimit() throws Exception {
        String path = startCall(30);
        for (int i = 2; i <= 8; i++) request("POST", path + "/join", i, "", 200);
        request("POST", path + "/join", 9, "", 409);
    }

    @Test
    void badRequests() throws Exception {
        request("POST", "/groups/40/calls", 1, "{}", 400);
        request("GET", "/calls/" + java.util.UUID.randomUUID(), 1, "", 404);
        String path = startCall(40);
        request("POST", path + "/join", 0, "", 400);
        request("PATCH", path + "/mute", 2, "{\"muted\":true}", 403);
    }
}
