import java.time.*;
import java.util.*;
import java.net.URI;
import java.net.http.*;
import org.apache.kafka.clients.consumer.*;
import org.apache.kafka.common.TopicPartition;
import com.fasterxml.jackson.databind.*;

/** Local smoke test. Reads existing partitions explicitly, never commits a consumer offset. */
public class VerifyReminder {
    static final ObjectMapper mapper = new ObjectMapper();
    static final HttpClient http=HttpClient.newHttpClient();
    static final String base=System.getenv().getOrDefault("EVENT_URL","http://127.0.0.1:8083")
        +"/api/groups/temple-trip/events";

    static JsonNode api(String path, Object body) throws Exception {
        var request=HttpRequest.newBuilder(URI.create(base+path)).timeout(Duration.ofSeconds(30))
            .header("X-User-Id","sasmitha").header("Content-Type","application/json");
        if (body!=null) request.POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body)));
        var response=http.send(request.build(),HttpResponse.BodyHandlers.ofString());
        if(response.statusCode()/100!=2) throw new IllegalStateException(response.statusCode()+" "+response.body());
        return mapper.readTree(response.body());
    }

    public static void main(String[] args) throws Exception {
        var env=System.getenv();
        String topic=env.getOrDefault("KAFKA_TOPIC","circleup.events.reminder-due.v1");
        String broker=env.getOrDefault("KAFKA_BOOTSTRAP_SERVERS","127.0.0.1:9092");
        Instant start=Instant.now().plusSeconds(600);
        var event=api("",Map.of("title","Kafka check "+UUID.randomUUID().toString().substring(0,8),
            "startsAt",start.toString(),"endsAt",start.plusSeconds(3600).toString(),
            "capacity",2,"reminders",List.of(15)));
        String id=event.required("id").asText();
        System.out.println("Created test event "+id+". Waiting for a broker acknowledgement...");
        JsonNode status=null;
        for(int i=0;i<60;i++) {
            status=api("/"+id+"/reminders",null).get(0);
            if(status.hasNonNull("publishedAt")) break;
            if(i%5==0) System.out.println(status);
            Thread.sleep(2000);
        }
        if(status==null || !status.hasNonNull("publishedAt"))
            throw new IllegalStateException("Not published in two minutes. Check Start-Kafka and Event Service. "+status);
        Map<String,Object> opts=Map.of("bootstrap.servers",broker,"enable.auto.commit",false,
            "key.deserializer","org.apache.kafka.common.serialization.StringDeserializer",
            "value.deserializer","org.apache.kafka.common.serialization.StringDeserializer",
            "default.api.timeout.ms",15000);
        try(var reader=new KafkaConsumer<String,String>(opts)) {
            long offset=status.required("kafkaOffset").asLong();
            var part=new TopicPartition(topic,status.required("kafkaPartition").asInt());
            reader.assign(List.of(part));
            reader.seek(part,offset);
            for(int i=0;i<20;i++) {
                for(var rec:reader.poll(Duration.ofSeconds(1))){
                    if(rec.offset()!=offset) continue;
                    var payload=mapper.readTree(rec.value());
                    if(!id.equals(rec.key()) || !id.equals(payload.path("eventId").asText()) ||
                       !status.required("messageId").equals(payload.path("messageId")) ||
                       !"ReminderDue".equals(payload.path("type").asText()))
                        throw new IllegalStateException("Incorrect record at acknowledged offset");
                    System.out.println("PASS - ReminderDue read from "+part+" offset "+offset);
                    System.out.println(payload.toPrettyString());
                    return;
                }
            }
            throw new IllegalStateException("No matching Kafka record at the saved offset");
        }
    }
}
