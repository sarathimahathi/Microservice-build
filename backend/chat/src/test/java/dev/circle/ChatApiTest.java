package dev.circle;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;

class ChatApiTest {
    @Test void rejectsPlainMediaAndEmptyCiphertext() {
        ChatApi api=new ChatApi(null,null);
        for (var file:new MockMultipartFile[]{
            new MockMultipartFile("file","photo.png","image/png",new byte[]{1,2}),
            new MockMultipartFile("file","attachment.pgp","application/octet-stream",new byte[0])})
            assertEquals(415,assertThrows(ResponseStatusException.class,()->api.upload(null,null,file,"",null)).getStatusCode().value());
    }
}
