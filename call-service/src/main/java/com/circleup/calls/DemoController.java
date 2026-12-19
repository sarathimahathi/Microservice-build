package com.circleup.calls;

import java.util.*;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/demo")
public class DemoController {
    private final DemoDirectory directory;
    public DemoController(DemoDirectory directory) { this.directory=directory; }
    public record Name(String name) {}
    public record Invite(UUID invite) {}

    @PostMapping("/guests")
    public ResponseEntity<DemoDirectory.Guest> guest(@RequestBody Name input) {
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore()).body(directory.register(input.name()));
    }

    @PostMapping("/groups")
    @ResponseStatus(HttpStatus.CREATED)
    public DemoDirectory.Group create(@RequestHeader(value="Authorization",required=false) String auth,@RequestBody Name input) {
        return directory.create(directory.identify(auth),input.name());
    }

    @PostMapping("/groups/join")
    public DemoDirectory.Group join(@RequestHeader(value="Authorization",required=false) String auth,@RequestBody Invite input) {
        return directory.join(directory.identify(auth),input.invite());
    }

    @GetMapping("/groups")
    public List<DemoDirectory.Group> groups(@RequestHeader(value="Authorization",required=false) String auth) {
        return directory.groups(directory.identify(auth));
    }

    @GetMapping("/groups/{group}/members")
    public Map<Long,String> members(@RequestHeader(value="Authorization",required=false) String auth,@PathVariable long group) {
        return directory.names(directory.identify(auth),group);
    }
}
