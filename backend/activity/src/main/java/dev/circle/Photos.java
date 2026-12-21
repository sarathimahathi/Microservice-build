package dev.circle;
import java.util.*;
import java.io.*;
import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;
import io.minio.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api/activity/{id}/photos")
public class Photos {
    private final JdbcClient db;
    private final Activity app;
    private final String bucket="circle-albums";
    private final MinioClient store=MinioClient.builder().endpoint("http://objects:8333")
        .region("us-east-1").credentials("circleapp",System.getenv("MINIO_PASSWORD")).build();
    Photos(JdbcClient db,Activity app){this.db=db;this.app=app;}

    private synchronized void ensureBucket() throws Exception{
        if(!store.bucketExists(BucketExistsArgs.builder().bucket(bucket).build()))
            store.makeBucket(MakeBucketArgs.builder().bucket(bucket).build());
    }
    Activity.Rules check(UUID id,Jwt u){
        var rules=app.check(id,u).rules();
        if(!rules.photos())throw new ResponseStatusException(FORBIDDEN);
        return rules;
    }
    @GetMapping
    public List<UUID> album(@PathVariable UUID id,@AuthenticationPrincipal Jwt u){
        check(id,u);
        return db.sql("select id from images where gid=? order by created desc").param(id).query(UUID.class).list();
    }
    @GetMapping(value="/{image}",produces="image/jpeg")
    public byte[] get(@PathVariable UUID id,@AuthenticationPrincipal Jwt u,@PathVariable UUID image,@RequestParam(defaultValue="false") boolean thumb)throws Exception{
        check(id,u);
        if(!db.sql("select exists(select 1 from images where gid=? and id=?)").params(id,image).query(Boolean.class).single())
            throw new ResponseStatusException(NOT_FOUND);
        try(var stream=store.getObject(GetObjectArgs.builder().bucket(bucket).object(image+(thumb?"-small":"")).build())){
            return stream.readAllBytes();
        }
    }
    static byte[] jpeg(BufferedImage src,int max)throws IOException{
        double ratio=Math.min(1.0,(double)max/Math.max(src.getWidth(),src.getHeight()));
        int w=Math.max(1,(int)(ratio*src.getWidth())),h=Math.max(1,(int)(ratio*src.getHeight()));
        var target=new BufferedImage(w,h,BufferedImage.TYPE_INT_RGB);
        var graphics=target.createGraphics();
        graphics.drawImage(src,0,0,w,h,null);graphics.dispose();
        var bytes=new ByteArrayOutputStream();
        ImageIO.write(target,"jpeg",bytes);
        return bytes.toByteArray();
    }
    void put(String key,byte[] data)throws Exception{
        store.putObject(PutObjectArgs.builder().bucket(bucket).object(key).contentType("image/jpeg")
            .stream(new ByteArrayInputStream(data),data.length,-1).build());
    }
    @PostMapping(consumes="multipart/form-data")
    @Transactional(rollbackFor=Exception.class)
    public void upload(@PathVariable UUID id,@AuthenticationPrincipal Jwt u,@RequestParam MultipartFile file)throws Exception{
        var r=check(id,u);
        if(file.getSize()>r.imageMb()*1048576L)throw new ResponseStatusException(PAYLOAD_TOO_LARGE);
        BufferedImage src;
        try(var input=ImageIO.createImageInputStream(file.getInputStream())){
            var readers=ImageIO.getImageReaders(input);
            if(!readers.hasNext())throw new ResponseStatusException(UNSUPPORTED_MEDIA_TYPE);
            var reader=readers.next();
            try{
                reader.setInput(input);
                if(!Set.of("JPEG","PNG").contains(reader.getFormatName().toUpperCase())
                    ||(long)reader.getWidth(0)*reader.getHeight(0)>20000000)throw new ResponseStatusException(UNSUPPORTED_MEDIA_TYPE);
                src=reader.read(0);
            }finally{reader.dispose();}
        }
        byte[] full=jpeg(src,6000),small=jpeg(src,320);
        Ledger.lock(db,id);
        long used=db.sql("select coalesce(sum(bytes),0) from images where gid=?").param(id).query(Long.class).single();
        if(used+full.length+small.length>r.storageMb()*1048576L)throw new ResponseStatusException(PAYLOAD_TOO_LARGE);
        ensureBucket();
        UUID image=UUID.randomUUID();
        put(image.toString(),full);put(image+"-small",small);
        db.sql("insert into images(id,gid,bytes) values(?,?,?)").params(image,id,full.length+small.length).update();
        app.post(id,u,"photo","Photo",image.toString());
    }
}
