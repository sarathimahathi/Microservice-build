package com.circleup.events;

import com.circleup.events.rpc.EventApi.*;
import com.circleup.events.rpc.EventsGrpc;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import jakarta.validation.Validator;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import java.util.*;
import java.time.*;
import java.util.function.Function;

@Component
class GrpcEvents extends EventsGrpc.EventsImplBase {
    private final EventService events;
    private final Access access;
    private final Validator validator;
    GrpcEvents(EventService events, Access access, Validator validator) {
        this.events=events;
        this.access=access;
        this.validator=validator;
    }

    private <T> void execute(String group,StreamObserver<T> out,Function<String,T> work) {
        try {
            if(group.isBlank()) throw new IllegalArgumentException();
            String user=access.member(group,GrpcServer.USER.get());
            T result=work.apply(user);
            out.onNext(result);
            out.onCompleted();
        } catch(ResponseStatusException ex) {
            Status status=switch(ex.getStatusCode().value()) {
                case 400 -> Status.INVALID_ARGUMENT;
                case 401 -> Status.UNAUTHENTICATED;
                case 403 -> Status.PERMISSION_DENIED;
                case 404 -> Status.NOT_FOUND;
                case 409 -> Status.FAILED_PRECONDITION;
                default -> Status.INTERNAL;
            };
            out.onError(status.withDescription(ex.getReason()).asRuntimeException());
        } catch(IllegalArgumentException | DateTimeException ex) {
            out.onError(Status.INVALID_ARGUMENT.withDescription("Check group, UUID, dates and allowed values").asRuntimeException());
        } catch(RuntimeException ex) {
            org.slf4j.LoggerFactory.getLogger(getClass()).error("Event RPC failed",ex);
            out.onError(Status.INTERNAL.withDescription("Unable to complete event request").asRuntimeException());
        }
    }

    private static String text(Object value) {
        if(value instanceof java.sql.Timestamp t) return t.toInstant().toString();
        if(value instanceof OffsetDateTime t) return t.toInstant().toString();
        return Objects.toString(value,"");
    }
    private static UUID id(EventRef ref){return UUID.fromString(ref.getEventId());}
    private static Instant optionalTime(String date){return date.isBlank()?null:Instant.parse(date);}
    private EventRequest request(Details d) {
        var req=new EventRequest(d.getTitle(),d.getDescription(),d.getVenue(),Instant.parse(d.getStartsAt()),
            Instant.parse(d.getEndsAt()),d.getCapacity(),null,d.getRemindersList(),optionalTime(d.getDeadline()),
            d.getFrequency().isBlank()?null:d.getFrequency(),d.hasOccurrences()?d.getOccurrences():null,
            d.getTimeZone().isBlank()?null:d.getTimeZone());
        var errors=validator.validate(req);
        if(!errors.isEmpty()){
            var error=errors.iterator().next();
            throw new ResponseStatusException(org.springframework.http.HttpStatus.BAD_REQUEST,
                error.getPropertyPath()+" "+error.getMessage());
        }
        return req;
    }
    private EventView view(Event e) {
        return EventView.newBuilder()
            .setRef(EventRef.newBuilder().setGroupId(e.groupId()).setEventId(text(e.id())))
            .setTitle(e.title()).setOrganizer(e.organizer()).setVenue(text(e.venue()))
            .setDescription(text(e.description())).setStartsAt(text(e.startsAt())).setEndsAt(text(e.endsAt()))
            .setCapacity(e.capacity()).setGoing(e.going()).setWaiting(e.waiting()).setStatus(e.getStatus())
            .setCancellationReason(text(e.cancellationReason())).setDeadline(text(e.deadline()))
            .addAllReminders(e.reminders()).setSeriesId(text(e.seriesId()))
            .setOccurrence(e.occurrence()==null?0:e.occurrence()).setFrequency(text(e.frequency())).build();
    }

    @Override public void createEvent(CreateRequest r,StreamObserver<EventView> out) {
        execute(r.getGroupId(),out,user->view(events.save(r.getGroupId(),user,null,request(r.getDetails()))));
    }
    @Override public void getEvent(EventRef r,StreamObserver<EventView> out) {
        execute(r.getGroupId(),out,user->view(events.get(r.getGroupId(),id(r))));
    }
    @Override public void listEvents(ListRequest r,StreamObserver<EventPage> out) {
        execute(r.getGroupId(),out,user->{
            String scope=switch(r.getScope()){
                case CREATED -> "/mine/created";
                case ATTENDING -> "/mine/attending";
                case ALL -> "";
                default -> throw new IllegalArgumentException();
            };
            var list=events.list(r.getGroupId(),r.getStatus().isBlank()?"ALL":r.getStatus(),r.getPage(),
                r.getQuery(),optionalTime(r.getFrom()),optionalTime(r.getTo()),user,scope);
            return EventPage.newBuilder().addAllEvents(list.stream().map(this::view).toList()).build();
        });
    }
    @Override public void updateEvent(UpdateRequest r,StreamObserver<EventView> out) {
        var ref=r.getRef();
        execute(ref.getGroupId(),out,user->view(events.save(ref.getGroupId(),user,id(ref),request(r.getDetails()))));
    }
    @Override public void cancelEvent(CancelRequest r,StreamObserver<EventView> out) {
        var ref=r.getRef();
        execute(ref.getGroupId(),out,user->{
            if(r.getReason().length()>500) throw new IllegalArgumentException();
            return view(events.cancel(ref.getGroupId(),id(ref),user,r.getReason()));
        });
    }
    @Override public void respond(RsvpRequest r,StreamObserver<EventView> out) {
        var ref=r.getRef();
        execute(ref.getGroupId(),out,user->{
            if(r.getAnswer()==RsvpRequest.Answer.UNSPECIFIED || r.getAnswer()==RsvpRequest.Answer.UNRECOGNIZED)
                throw new IllegalArgumentException();
            return view(events.respond(ref.getGroupId(),id(ref),user,r.getAnswer().name()));
        });
    }
    @Override public void listParticipants(EventRef r,StreamObserver<Roster> out) {
        execute(r.getGroupId(),out,user->{
            var b=Roster.newBuilder();
            for(var p:events.participants(r.getGroupId(),id(r)))
                b.addParticipants(Participant.newBuilder().setUserId(text(p.get("userId")))
                    .setResponse(text(p.get("response"))).setRespondedAt(text(p.get("respondedAt"))));
            return b.build();
        });
    }
    @Override public void getHistory(EventRef r,StreamObserver<History> out) {
        execute(r.getGroupId(),out,user->{
            var b=History.newBuilder();
            for(var h:events.history(r.getGroupId(),id(r)))
                b.addRevisions(Revision.newBuilder().setAction(text(h.get("action"))).setActor(text(h.get("actor")))
                    .setChangedAt(text(h.get("changedAt"))).setSnapshotJson(text(h.get("snapshot"))));
            return b.build();
        });
    }
    @Override public void getReminders(EventRef r,StreamObserver<Schedule> out) {
        execute(r.getGroupId(),out,user->{
            var b=Schedule.newBuilder();
            for(var m:events.schedule(r.getGroupId(),id(r))) {
                var item=Reminder.newBuilder().setDueAt(text(m.get("dueAt"))).setQueuedAt(text(m.get("queuedAt")))
                    .setMessageId(text(m.get("messageId"))).setPublishedAt(text(m.get("publishedAt")))
                    .setLastError(text(m.get("lastError"))).setSuppressedAt(text(m.get("suppressedAt")));
                if(m.get("attempts") instanceof Number n) item.setAttempts(n.intValue());
                if(m.get("kafkaOffset") instanceof Number n) item.setKafkaOffset(n.longValue());
                if(m.get("kafkaPartition") instanceof Number n) item.setKafkaPartition(n.intValue());
                b.addReminders(item);
            }
            return b.build();
        });
    }
}
