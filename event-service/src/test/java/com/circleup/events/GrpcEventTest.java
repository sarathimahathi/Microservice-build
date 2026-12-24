package com.circleup.events;

import com.circleup.events.rpc.EventApi.*;
import com.circleup.events.rpc.EventsGrpc;
import io.grpc.*;
import io.grpc.stub.MetadataUtils;
import io.grpc.health.v1.*;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={"spring.datasource.url=${TEST_DB_URL}","circle.kafka.enabled=false","circle.grpc.port=0"})
@AutoConfigureMockMvc
@ActiveProfiles("local")
@EnabledIfEnvironmentVariable(named="TEST_DB_URL",matches="jdbc:postgresql:.*")
class GrpcEventTest {
    @Autowired GrpcServer server;
    @Autowired MockMvc rest;
    ManagedChannel channel;
    static final String GROUP="temple-trip";
    @BeforeEach void connect() {
        channel=ManagedChannelBuilder.forAddress("127.0.0.1",server.port()).usePlaintext().build();
    }
    @AfterEach void close() throws Exception {channel.shutdownNow().awaitTermination(5,TimeUnit.SECONDS);}
    EventsGrpc.EventsBlockingStub as(String user) {
        Metadata meta=new Metadata();
        meta.put(Metadata.Key.of("x-user-id",Metadata.ASCII_STRING_MARSHALLER),user);
        return EventsGrpc.newBlockingStub(channel).withInterceptors(MetadataUtils.newAttachHeadersInterceptor(meta))
            .withDeadlineAfter(15,TimeUnit.SECONDS);
    }
    Details details() {
        var time=Instant.now().plusSeconds(7200);
        return Details.newBuilder().setTitle("RPC "+UUID.randomUUID()).setCapacity(2)
            .setStartsAt(time.toString()).setEndsAt(time.plusSeconds(3600).toString())
            .addReminders(10).addReminders(30).build();
    }
    EventView create(Details d) {
        return as("sasmitha").createEvent(CreateRequest.newBuilder().setGroupId(GROUP).setDetails(d).build());
    }
    void fails(Status.Code expected,Runnable call){
        assertEquals(expected,assertThrows(StatusRuntimeException.class,call::run).getStatus().getCode());
    }
    @Test void healthAndMetadata(){
        var health=HealthGrpc.newBlockingStub(channel).withDeadlineAfter(10,TimeUnit.SECONDS);
        assertEquals(HealthCheckResponse.ServingStatus.SERVING,health.check(HealthCheckRequest.newBuilder()
            .setService(EventsGrpc.SERVICE_NAME).build()).getStatus());
        var list=ListRequest.newBuilder().setGroupId(GROUP).build();
        fails(Status.Code.UNAUTHENTICATED,()->EventsGrpc.newBlockingStub(channel).listEvents(list));
        fails(Status.Code.PERMISSION_DENIED,()->as("outsider").listEvents(list));
    }
    @Test void sameDataOverRestAndGrpc() throws Exception {
        var d=details();
        var ref=create(d).getRef();
        assertEquals(d.getTitle(),as("sarathi").getEvent(ref).getTitle());
        rest.perform(get("/api/groups/temple-trip/events/"+ref.getEventId()).header("X-User-Id","sarathi"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.title").value(d.getTitle()));
        assertEquals(1,as("sasmitha").listEvents(ListRequest.newBuilder().setGroupId(GROUP)
            .setScope(ListRequest.Scope.CREATED).setQuery(d.getTitle()).build()).getEventsCount());
        assertEquals(2,as("sarathi").getReminders(ref).getRemindersCount());
    }
    @Test void editCancelHistory(){
        var d=details();
        var ref=create(d).getRef();
        var edit=UpdateRequest.newBuilder().setRef(ref).setDetails(d.toBuilder().setVenue("Chennai")).build();
        fails(Status.Code.PERMISSION_DENIED,()->as("sarathi").updateEvent(edit));
        assertEquals("Chennai",as("sasmitha").updateEvent(edit).getVenue());
        var cancel=CancelRequest.newBuilder().setRef(ref).setReason("Rain").build();
        fails(Status.Code.PERMISSION_DENIED,()->as("sarathi").cancelEvent(cancel));
        assertEquals("CANCELLED",as("sasmitha").cancelEvent(cancel).getStatus());
        assertEquals(0,as("sarathi").getReminders(ref).getRemindersCount());
        assertEquals(3,as("sarathi").getHistory(ref).getRevisionsCount());
    }
    @Test void capacityWaitlistAndRoster(){
        var ref=create(details()).getRef();
        var going=RsvpRequest.newBuilder().setRef(ref).setAnswer(RsvpRequest.Answer.GOING).build();
        assertEquals(2,as("sarathi").respond(going).getGoing());
        fails(Status.Code.FAILED_PRECONDITION,()->as("padmanaban").respond(going));
        as("padmanaban").respond(going.toBuilder().setAnswer(RsvpRequest.Answer.WAITLISTED).build());
        assertEquals(0,as("sarathi").respond(going.toBuilder().setAnswer(RsvpRequest.Answer.MAYBE).build()).getWaiting());
        var roster=as("sarathi").listParticipants(ref);
        assertTrue(roster.getParticipantsList().stream().anyMatch(p->p.getUserId().equals("padmanaban")&&p.getResponse().equals("GOING")));
    }
    @Test void invalidInputsAndGroupIsolation(){
        fails(Status.Code.INVALID_ARGUMENT,()->create(details().toBuilder().setCapacity(0).build()));
        var ref=create(details()).getRef();
        fails(Status.Code.INVALID_ARGUMENT,()->as("sarathi").getEvent(ref.toBuilder().setEventId("bad").build()));
        fails(Status.Code.NOT_FOUND,()->as("sarathi").getEvent(ref.toBuilder().setGroupId("weekend").build()));
        fails(Status.Code.INVALID_ARGUMENT,()->as("sarathi").respond(RsvpRequest.newBuilder().setRef(ref).build()));
    }
}
