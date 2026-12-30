package dev.circle;


import java.util.*;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/chat")
public class ChatApi {
    private final ChatStore store;
    private final ChatSocket socket;
    ChatApi(ChatStore store,ChatSocket socket) { this.store=store; this.socket=socket; }
    record Text(String body, UUID request) {}
    record Receipt(List<Long> ids,boolean read) {}
    enum Scope { me, everyone }

    @GetMapping("/deletions")
    public List<ChatStore.Deletion> deletions(@AuthenticationPrincipal Jwt jwt) {
        return store.deletions(store.user(jwt));
    }

    @DeleteMapping("/{room}/messages/{id}")
    public ChatStore.Deletion remove(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID room,
            @PathVariable long id,@RequestParam Scope scope) {
        var result=store.remove(room,id,store.user(jwt),scope==Scope.everyone);
        socket.push(result.recipients(),result.event());
        return result.event();
    }

    @GetMapping("/pending")
    public List<ChatStore.Message> pending(@AuthenticationPrincipal Jwt jwt,@RequestParam long after) {
        return store.pending(store.user(jwt),after);
    }

    @GetMapping("/unread")
    public List<ChatStore.Unread> unread(@AuthenticationPrincipal Jwt jwt) {
        return store.unread(store.user(jwt));
    }

    record RoomAccess(String uid, boolean direct, List<String> members) {}

    @GetMapping("/{room}/access")
    public RoomAccess access(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID room) {
        String uid=store.user(jwt);
        var members=store.audience(room,uid).stream().map(ChatStore.Person::uid).toList();
        return new RoomAccess(uid,store.isDirect(room),members);
    }

    @GetMapping("/direct")
    public List<ChatStore.Direct> direct(@AuthenticationPrincipal Jwt jwt) { return store.directs(store.user(jwt)); }

    @PostMapping("/direct/{peer}")
    public Map<String,UUID> start(@AuthenticationPrincipal Jwt jwt,@PathVariable String peer) {
        String uid=store.user(jwt);
        UUID id=store.start(uid,peer);
        socket.push(List.of(peer,uid),Map.of("type","direct"));
        return Map.of("id",id);
    }

    @GetMapping("/{room}/messages")
    public List<ChatStore.Message> messages(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID room,
            @RequestParam(required=false) Long before,@RequestParam(required=false) Long after,
            @RequestParam(defaultValue="false") boolean attachments) {
        return store.history(room,store.user(jwt),before,after,attachments);
    }

    @PostMapping("/{room}/messages")
    public ChatStore.Message send(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID room,@RequestBody Text text) {
        return socket.publish(store.send(room,store.user(jwt),text.body,null,text.request));
    }

    @GetMapping("/{room}/sent/{request}")
    public List<ChatStore.Message> sent(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID room,
            @PathVariable UUID request) {
        String uid=store.user(jwt);
        store.audience(room,uid);
        return store.sent(room,uid,request);
    }

    @PostMapping("/{room}/receipts")
    public void receipt(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID room,@RequestBody Receipt receipt) {
        for(long id:store.acknowledge(room,store.user(jwt),receipt.ids,receipt.read)) {
            var m=store.message(id);
            socket.push(List.of(m.sender()),Map.of("type","receipt","room",room,"id",m.id(),
                "delivered",m.delivered(),"seen",m.seen()));
        }
    }

    @PostMapping("/{room}/media")
    public ChatStore.Message upload(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID room,
            @RequestParam MultipartFile file,@RequestParam(defaultValue="") String body,
            @RequestParam(required=false) UUID request) throws java.io.IOException {
        if(!"application/octet-stream".equals(file.getContentType()) || file.isEmpty() || file.getSize()>8650752)
            throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
        var sealed=new ChatStore.FileData("attachment.pgp","application/octet-stream",file.getBytes());
        return socket.publish(store.send(room,store.user(jwt),body,sealed,request));
    }

    @GetMapping("/{room}/media/{id}")
    public ResponseEntity<byte[]> media(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID room,@PathVariable long id) {
        var f=store.file(room,store.user(jwt),id);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(f.mime()))
            .cacheControl(CacheControl.noStore())
            .header(HttpHeaders.CONTENT_DISPOSITION,ContentDisposition.attachment().filename(f.filename()).build().toString())
            .body(f.content());
    }
}

