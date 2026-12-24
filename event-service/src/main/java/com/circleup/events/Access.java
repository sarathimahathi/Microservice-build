package com.circleup.events;

import java.util.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.NotNull;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api/local")
@Transactional
class Access {
    private final JdbcTemplate db;
    Access(JdbcTemplate db) { this.db=db; }

    record Entry(@NotNull @Pattern(regexp="[a-zA-Z0-9_-]{1,64}",message="Use 1–64 letters, numbers, underscores or hyphens") String id) {}

    String user(String id) {
        if (id==null) throw new ResponseStatusException(UNAUTHORIZED,"Supply X-User-Id");
        if (!db.queryForObject("SELECT EXISTS(SELECT FROM local_users WHERE id=?)",Boolean.class,id))
            throw new ResponseStatusException(FORBIDDEN,"Unknown local user");
        return id;
    }
    String member(String group,String id) {
        user(id);
        if (!db.queryForObject("SELECT EXISTS(SELECT FROM members WHERE group_id=? AND user_id=?)",Boolean.class,group,id))
            throw new ResponseStatusException(FORBIDDEN,"Group membership required");
        return id;
    }

    @GetMapping
    Map<String,Object> directory() {
        return Map.of("users", db.queryForList("SELECT id FROM local_users ORDER BY id",String.class),
            "groups",db.queryForList("SELECT id,owner_id AS owner FROM local_groups ORDER BY id"),
            "members",db.queryForList("SELECT group_id AS team,user_id AS person FROM members ORDER BY user_id"));
    }

    @PostMapping("/users")
    Entry addUser(@Valid @RequestBody Entry e) {
        db.update("INSERT INTO local_users VALUES(?)",e.id());
        return e;
    }

    @PostMapping("/groups")
    Entry addGroup(@RequestHeader("X-User-Id") String actor,@Valid @RequestBody Entry e) {
        db.update("INSERT INTO local_groups VALUES(?,?)",e.id(),user(actor));
        db.update("INSERT INTO members VALUES(?,?)",e.id(),actor);
        return e;
    }

    @PostMapping("/groups/{group}/members")
    Entry invite(@RequestHeader("X-User-Id") String actor,@PathVariable String group,@Valid @RequestBody Entry e) {
        if (!db.queryForObject("SELECT EXISTS(SELECT FROM local_groups WHERE id=? AND owner_id=?)",Boolean.class,group,actor))
            throw new ResponseStatusException(FORBIDDEN,"Group owner only");
        db.update("INSERT INTO members VALUES(?,?)",group,user(e.id()));
        return e;
    }
}
