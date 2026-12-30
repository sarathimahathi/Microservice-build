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
    private static volatile int providerStatus=200;
    private final HttpClient client = HttpClient.newHttpClient();
    private final ObjectMapper mapper = new ObjectMapper();

    private static final String schema = "test_" + java.util.UUID.randomUUID().toString().replace("-","");
    private static java.sql.Connection db;
    private static com.sun.net.httpserver.HttpServer mock;
    private static final java.util.List<String> actions = new java.util.concurrent.CopyOnWriteArrayList<>();

    static final String[] auth = new String[18];
    @BeforeAll
    static void start() throws Exception {
        String url = System.getenv("TEST_DB_URL");
        Assumptions.assumeTrue(url != null, "Set TEST_DB_URL for PostgreSQL integration tests");
        db = java.sql.DriverManager.getConnection(url,System.getenv().getOrDefault("DB_USER","postgres"),
                System.getenv().getOrDefault("DB_PASSWORD",""));
        db.createStatement().execute("CREATE SCHEMA " + schema);
        mock = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1",0),0);
        mock.createContext("/twirp/livekit.RoomService/", exchange -> {
            var token = exchange.getRequestHeaders().getFirst("Authorization").substring(7);
            var grant = com.auth0.jwt.JWT.require(com.auth0.jwt.algorithms.Algorithm.HMAC256("test-secret"))
                    .withIssuer("test-key").build().verify(token).getClaim("video").asMap();
            String action = exchange.getRequestURI().getPath();
            if (action.endsWith("CreateRoom")) {
                int max = new ObjectMapper().readTree(exchange.getRequestBody()).required("max_participants").asInt();
                if (max != 15 && max != 2) { exchange.sendResponseHeaders(400,-1);exchange.close();return; }
            }
            if (providerStatus!=200) {
                byte[] bytes = "<!DOCTYPE html>private upstream error".getBytes();
                exchange.sendResponseHeaders(providerStatus,bytes.length);
                exchange.getResponseBody().write(bytes);
                exchange.close();
                return;
            }
            String permission = action.endsWith("Room") ? "roomCreate" : "roomAdmin";
            if (Boolean.TRUE.equals(grant.get(permission))) actions.add(action);
            exchange.sendResponseHeaders(200,2);
            exchange.getResponseBody().write("{}".getBytes());
            exchange.close();
        });
        mock.start();
        server = (ServletWebServerApplicationContext)
                SpringApplication.run(CallApplication.class, "--server.port=0", "--circleup.grpc.port=0",
                        "--spring.datasource.url=" + url, "--spring.datasource.hikari.schema=" + schema,
                        "--livekit.key=test-key","--livekit.secret=test-secret",
                        "--livekit.url=ws://127.0.0.1:" + mock.getAddress().getPort());
        base = "http://127.0.0.1:" + server.getWebServer().getPort() + "/api/v1";
        DemoDirectory d = server.getBean(DemoDirectory.class);
        for(int i=1;i<=16;i++) auth[i]="Bearer "+d.register("Guest "+i).token();
        for(int i=1;i<=70;i++) {
            var group=d.create(1,"Group "+i);
            if (i%10==0) for(int j=2;j<=16;j++) d.join(j,group.invite());
        }
        auth[0]="Bearer invalid";
    }

    @AfterEach
    void clearCalls() throws Exception {
        db.createStatement().execute("TRUNCATE "+schema+".call_sessions, "+schema+".call_rooms, "+
                schema+".call_invites, "+schema+".meeting_links, "+schema+".direct_reminders");
    }

    @AfterAll
    static void stop() throws Exception {
        if (server != null) server.close();
        if (mock != null) mock.stop(0);
        if (db != null) {
            db.createStatement().execute("DROP SCHEMA " + schema + " CASCADE");
            db.close();
        }
    }

    private JsonNode request(String method, String path, int user, String body, int status) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(base + path))
                .header("Content-Type", "application/json")
                .header("Authorization",auth[user])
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
    void busyMemberCannotStartOrJoinAnotherGroup() throws Exception {
        String a=startCall(10);
        request("POST",a+"/join",2,"",200);
        for(int user:new int[]{1,2})
            assertTrue(request("POST","/groups/20/calls",user,"{\"type\":\"VIDEO\"}",409).get("message").asText().contains("Group 10"));
        assertEquals(0,request("GET","/groups/20/calls",3,"",200).size());
        var b="/calls/"+request("POST","/groups/20/calls",3,"{\"type\":\"AUDIO\"}",201).get("id").asText();
        request("POST",b+"/join",1,"",409);
        request("POST",b+"/join",2,"",409);
        request("POST",b+"/token",2,"",403);
        request("POST",a+"/join",2,"",200);
        request("POST",a+"/leave",2,"",200);
        request("POST",b+"/join",2,"",200);
        request("POST",a+"/end",1,"",200);
        request("POST",b+"/join",1,"",200);
    }

    @Test
    void simultaneousStartsFromTwoDevices() throws Exception {
        var sends=java.util.stream.IntStream.of(10,20).mapToObj(group->
            client.sendAsync(HttpRequest.newBuilder(URI.create(base+"/groups/"+group+"/calls"))
                .header("Authorization",auth[1]).header("Content-Type","application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"type\":\"AUDIO\"}")).build(),
                HttpResponse.BodyHandlers.ofString())).toList();
        assertEquals(java.util.List.of(201,409),sends.stream().map(f->f.join().statusCode()).sorted().toList());
        assertEquals(1,request("GET","/groups/10/calls",1,"",200).size()+request("GET","/groups/20/calls",1,"",200).size());
    }

    @Test
    void abandonedStartDoesNotBlockMemberForever() throws Exception {
        startCall(10);
        db.createStatement().execute("UPDATE "+schema+".call_sessions SET joined_at=now()-interval '4 minutes'");
        server.getBean(SessionCleanup.class).cleanup();
        startCall(20);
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
        for (int i = 2; i <= 15; i++) request("POST", path + "/join", i, "", 200);
        request("POST", path + "/join", 16, "", 409);
        request("POST", path + "/leave", 15, "", 200);
        request("POST", path + "/join", 16, "", 200);
    }

    @Test
    void badRequests() throws Exception {
        request("POST", "/groups/40/calls", 1, "{}", 400);
        request("GET", "/calls/" + java.util.UUID.randomUUID(), 1, "", 404);
        String path = startCall(40);
        request("POST", path + "/join", 0, "", 401);
        request("PATCH", path + "/mute", 2, "{\"muted\":true}", 403);
    }

    @Test
    void signedTicketsAndRoomCleanup() throws Exception {
        String path = startCall(50);
        request("POST",path+"/token",2,"",403);
        request("POST",path+"/join",2,"",200);
        request("POST",path+"/token",1,"",200);
        var ticket = request("POST",path+"/token",2,"",200);
        var jwt = com.auth0.jwt.JWT.require(com.auth0.jwt.algorithms.Algorithm.HMAC256("test-secret"))
                .withIssuer("test-key").build().verify(ticket.get("token").asText());
        assertEquals("2",jwt.getSubject());
        var grant = jwt.getClaim("video").asMap();
        assertEquals("circleup-"+path.substring(7),grant.get("room"));
        assertEquals(java.util.List.of("microphone","camera","screen_share"),grant.get("canPublishSources"));
        assertNull(grant.get("roomAdmin"));
        request("POST",path+"/heartbeat",2,"",204);
        request("POST",path+"/leave",2,"",200);
        request("POST",path+"/end",1,"",200);
        assertTrue(actions.stream().anyMatch(a -> a.endsWith("RemoveParticipant")));
        assertTrue(actions.stream().anyMatch(a -> a.endsWith("DeleteRoom")));
        var history = request("GET","/groups/50/calls",1,"",200);
        assertFalse(history.get(0).required("active").asBoolean());
    }

    @Test
    void staleSessionClosesAndVideoGrantIncludesCamera() throws Exception {
        var call = request("POST","/groups/60/calls",1,"{\"type\":\"VIDEO\"}",201);
        var path = "/calls/" + call.required("id").asText();
        var ticket = request("POST",path+"/token",1,"",200);
        var jwt = com.auth0.jwt.JWT.require(com.auth0.jwt.algorithms.Algorithm.HMAC256("test-secret"))
                .withIssuer("test-key").build().verify(ticket.get("token").asText());
        assertEquals(java.util.List.of("microphone","camera","screen_share"),jwt.getClaim("video").asMap().get("canPublishSources"));
        db.createStatement().execute("UPDATE " + schema + ".call_sessions SET media_seen=now()-interval '4 minutes' WHERE left_at IS NULL AND media_seen IS NOT NULL");
        server.getBean(SessionCleanup.class).cleanup();
        assertFalse(request("GET",path,1,"",200).get("active").asBoolean());
    }

    @Test
    void twoUsersCompeteForLastSlot() throws Exception {
        String path = startCall(70);
        for (int i=2; i<=14; i++) request("POST",path+"/join",i,"",200);
        var sends = java.util.stream.IntStream.of(15,16).mapToObj(id ->
            client.sendAsync(HttpRequest.newBuilder(URI.create(base+path+"/join"))
                .header("Authorization",auth[id]).POST(HttpRequest.BodyPublishers.noBody()).build(),
                HttpResponse.BodyHandlers.ofString())).toList();
        assertEquals(java.util.List.of(200,409),sends.stream().map(f->f.join().statusCode()).sorted().toList());
        assertEquals(15,request("GET",path,1,"",200).get("mutedByUser").size());
    }

    @Test
    void dynamicMembershipAndIsolation() throws Exception {
        var guest=request("POST","/demo/guests",0,"{\"name\":\"New person\"}",201);
        assertTrue(guest.hasNonNull("token"));
        var group=request("POST","/demo/groups",1,"{\"name\":\"Book club\"}",201);
        int gid=group.get("id").asInt();
        String path=startCall(gid);
        request("GET","/groups/"+gid+"/calls",10,"",403);
        request("GET",path,10,"",403);
        request("POST",path+"/join",10,"",403);
        request("POST",path+"/token",10,"",403);
        request("POST","/demo/groups/join",10,mapper.writeValueAsString(java.util.Map.of("invite",group.get("invite"))),200);
        request("POST",path+"/join",10,"",200);
        request("POST",path+"/end",10,"",403);
        request("POST",path+"/end",1,"",200);
        var members=request("GET","/demo/groups/"+gid+"/members",10,"",200);
        assertEquals("Guest 10",members.get("10").asText());
    }

    @Test
    void providerErrorsRemainSafeJson() throws Exception {
        var group=request("POST","/demo/groups",1,"{\"name\":\"Provider errors\"}",201);
        String path=startCall(group.get("id").asInt());
        try {
            for(int status:new int[]{401,502,429}) {
                providerStatus=status;
                var error=request("POST",path+"/token",1,"",424);
                assertTrue(error.get("message").asText().contains("LiveKit CreateRoom: HTTP "+status));
                assertFalse(error.toString().contains("private upstream"));
            }
        } finally { providerStatus=200; }
        request("POST",path+"/leave",1,"",200);
    }

    @Test
    void guestLinkOnlyOpensInvitedGroup() throws Exception {
        request("POST","/demo/groups/11/link",2,"",403);
        String link=request("POST","/demo/groups/11/link",1,"",200).required("link").asText();
        var entry=request("POST","/demo/enter",0,"{\"link\":\""+link+"\",\"name\":\"Friend\"}",200);
        assertTrue(entry.path("group").path("invite").isNull());
        auth[17]="Bearer "+entry.required("guest").required("token").asText();
        request("GET","/groups/11/calls",17,"",200);
        request("GET","/groups/20/calls",17,"",403);
        request("POST","/demo/groups",17,"{\"name\":\"Another\"}",403);
        request("POST","/demo/groups/11/link",17,"",403);
        request("POST","/demo/enter",0,"{\"link\":\""+java.util.UUID.randomUUID()+"\",\"name\":\"Friend\"}",410);
    }
    private String dial() throws Exception {
        return "/calls/"+request("POST","/groups/10/calls",1,"{\"type\":\"VIDEO\",\"recipientId\":2}",201).get("id").asText();
    }

    @Test void privateScopeAndReservations() throws Exception {
        String path=dial();
        request("GET",path,3,"",403);
        request("POST",path+"/join",3,"",403);
        request("POST",path+"/token",2,"",403);
        assertEquals(0,request("GET","/groups/10/calls",3,"",200).size());
        request("POST","/groups/20/calls",2,"{\"type\":\"AUDIO\"}",409);
        request("POST",path+"/join",2,"",200);
        assertEquals(2,request("POST",path+"/join",2,"",200).get("mutedByUser").size());
        request("POST",path+"/decline",2,"",409);
        request("POST",path+"/leave",2,"",200);
        assertFalse(request("GET",path,1,"",200).get("active").asBoolean());
        var rs=db.createStatement().executeQuery("SELECT string_agg(event_type,',' ORDER BY event_id) FROM "+schema+".call_events WHERE call_id='"+path.substring(7)+"'");
        rs.next();
        assertEquals("CallStarted,CallRinging,CallEnded",rs.getString(1));
    }

    @Test void competingCallers() {
        var sends=java.util.stream.IntStream.of(1,3).mapToObj(user->
            client.sendAsync(HttpRequest.newBuilder(URI.create(base+"/groups/"+(user*10)+"/calls"))
                .header("Authorization",auth[user]).header("Content-Type","application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"type\":\"VIDEO\",\"recipientId\":2}")).build(),
                HttpResponse.BodyHandlers.ofString())).toList();
        assertEquals(java.util.List.of(201,409),sends.stream().map(f->f.join().statusCode()).sorted().toList());
    }

    @Test void rejectsAndTimeout() throws Exception {
        request("POST","/groups/10/calls",1,"{\"type\":\"VIDEO\",\"recipientId\":1}",400);
        request("POST","/groups/11/calls",1,"{\"type\":\"VIDEO\",\"recipientId\":2}",403);
        var stmt=db.createStatement();
        stmt.execute("INSERT INTO "+schema+".call_policy(group_id,allow_direct) VALUES (10,false)");
        try {request("POST","/groups/10/calls",1,"{\"type\":\"VIDEO\",\"recipientId\":2}",403);}
        finally {stmt.execute("DELETE FROM "+schema+".call_policy");}
        String a=dial();
        request("POST",a+"/decline",1,"",403);
        assertEquals("DECLINED",request("POST",a+"/decline",2,"",200).get("outcome").asText());
        String b=dial();
        stmt.execute("UPDATE "+schema+".call_rooms SET started_at=now()-interval '1 minute'");
        stmt.execute("UPDATE "+schema+".call_sessions SET joined_at=now()-interval '1 minute'");
        request("POST",b+"/join",2,"",409);
        server.getBean(SessionCleanup.class).cleanup();
        assertEquals("MISSED",request("GET",b,1,"",200).get("outcome").asText());
        dial();
    }

    @Test void expiredDirectTicket() throws Exception {
        String path=dial();
        var token=request("POST",path+"/token",1,"",200).get("token").asText();
        var check=(com.auth0.jwt.JWTVerifier.BaseVerification)com.auth0.jwt.JWT.require(
            com.auth0.jwt.algorithms.Algorithm.HMAC256("test-secret")).withIssuer("test-key");
        var ticket=check.build().verify(token);
        assertEquals(120,java.time.Duration.between(ticket.getIssuedAtAsInstant(),ticket.getExpiresAtAsInstant()).toSeconds());
        var later=java.time.Clock.fixed(ticket.getExpiresAtAsInstant().plusSeconds(1),java.time.ZoneOffset.UTC);
        assertThrows(com.auth0.jwt.exceptions.TokenExpiredException.class,()->check.build(later).verify(token));
    }

    private void webhook(String path,String event,String sid,String id,boolean valid) throws Exception {
        var body=mapper.writeValueAsString(java.util.Map.of("event",event,"id",id,"createdAt",java.time.Instant.now().getEpochSecond(),
            "room",java.util.Map.of("name","circleup-"+path.substring(7)),"participant",java.util.Map.of("identity","1","sid",sid)));
        var hash=java.util.Base64.getEncoder().encodeToString(java.security.MessageDigest.getInstance("SHA-256").digest(body.getBytes()));
        auth[17]=com.auth0.jwt.JWT.create().withIssuer("test-key").withExpiresAt(java.time.Instant.now().plusSeconds(60))
            .withClaim("sha256",valid?hash:"bad").sign(com.auth0.jwt.algorithms.Algorithm.HMAC256("test-secret"));
        request("POST","/livekit/webhook",17,body,valid?204:401);
    }

    @Test void webhookRecovery() throws Exception {
        String path=dial();
        request("POST",path+"/join",2,"",200);
        webhook(path,"room_finished","","bad",false);
        webhook(path,"participant_joined","A","first",true);
        webhook(path,"participant_left","A","gone",true);
        webhook(path,"participant_joined","B","again",true);
        webhook(path,"participant_left","A","gone",true);
        webhook(path,"participant_left","A","late",true);
        var rs=db.createStatement().executeQuery("SELECT media_sid,disconnected_at FROM "+schema+".call_sessions WHERE user_id=1");
        assertTrue(rs.next());
        assertEquals("B",rs.getString(1));
        assertNull(rs.getObject(2));
        webhook(path,"room_finished","","finished",true);
        assertFalse(request("GET",path,1,"",200).get("active").asBoolean());
    }
    @Test void unansweredGroupExpiresDespiteHeartbeat() throws Exception {
        String path="/calls/"+request("POST","/groups/10/calls",1,"{\"type\":\"AUDIO\"}",201).get("id").asText();
        db.createStatement().execute("UPDATE "+schema+".call_rooms SET started_at=now()-interval '1 minute'");
        request("POST",path+"/heartbeat",1,"",204);
        request("POST",path+"/join",2,"",409);
        server.getBean(SessionCleanup.class).cleanup();
        assertEquals("MISSED",request("GET",path,1,"",200).get("outcome").asText());
        request("POST","/groups/10/calls",1,"{\"type\":\"AUDIO\"}",201);
    }

    @Test void answeredGroupDoesNotExpire() throws Exception {
        String path="/calls/"+request("POST","/groups/10/calls",1,"{\"type\":\"AUDIO\"}",201).get("id").asText();
        request("POST",path+"/join",2,"",200);
        db.createStatement().execute("UPDATE "+schema+".call_rooms SET started_at=now()-interval '1 minute'");
        request("POST",path+"/leave",2,"",200);
        server.getBean(SessionCleanup.class).cleanup();
        assertTrue(request("GET",path,1,"",200).get("active").asBoolean());
    }
}
