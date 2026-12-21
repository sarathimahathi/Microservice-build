package dev.circle;
import java.math.BigDecimal;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api/activity/{id}/balances")
public class Ledger {
    private final JdbcClient db;
    private final Activity app;
    Ledger(JdbcClient db,Activity app){this.db=db;this.app=app;}
    record Debt(String from,String to,String debtor,String creditor,long paise){}
    static long units(String value){
        if(value==null||!value.matches("[0-9]{1,9}([.][0-9]{1,2})?"))throw new IllegalArgumentException();
        return new BigDecimal(value).movePointRight(2).longValueExact();
    }
    static long[] shares(long total,String mode,List<String> values,int count){
        if(total<1||total>10000000000L||count<1)throw new IllegalArgumentException();
        boolean equal=mode==null||mode.equals("equal");
        boolean exact="amount".equals(mode);
        if(!equal&&(!exact&&!"percent".equals(mode)||values==null||values.size()!=count))throw new IllegalArgumentException();
        long divisor=equal?count:10000;
        long sum=0;
        long[] result=new long[count], remainder=new long[count];
        for(int i=0;i<count;i++){
            long weight=equal?1:units(values.get(i));
            if(!exact&&weight>divisor)throw new IllegalArgumentException();
            sum+=weight;
            result[i]=exact?weight:total*weight/divisor;
            remainder[i]=exact?0:total*weight%divisor;
        }
        if(sum!=(exact?total:divisor))throw new IllegalArgumentException();
        // Give each leftover paisa to the largest remaining fraction.
        for(long left=total-Arrays.stream(result).sum();left>0;left--){
            int best=0;
            for(int i=1;i<count;i++)if(remainder[i]>remainder[best])best=i;
            result[best]++;remainder[best]=-1;
        }
        return result;
    }
    static String record(JdbcClient db,UUID id,Activity.Input input,List<Activity.Member> people,String payer){
        long total=units(input.detail());
        List<String> values=input.parts()==null?null:people.stream().map(p->input.parts().get(p.uid())).toList();
        if(input.parts()!=null&&input.parts().size()!=people.size())throw new IllegalArgumentException();
        long[] parts=shares(total,input.mode(),values,people.size());
        List<String> summary=new ArrayList<>();
        for(int i=0;i<people.size();i++){
            var p=people.get(i);
            long balance=(payer.equals(p.uid())?total:0)-parts[i];
            db.sql("insert into ledger(gid,uid,name,amount) values(?,?,?,?)").params(id,p.uid(),p.name(),balance).update();
            summary.add(p.name()+" ₹"+BigDecimal.valueOf(parts[i],2));
        }
        return "₹"+BigDecimal.valueOf(total,2)+" · "+String.join(", ",summary);
    }
    List<Debt> calculate(UUID id){
        Map<String,Long> net=new TreeMap<>();
        Map<String,String> names=new HashMap<>();
        db.sql("select uid,max(name),sum(amount) from ledger where gid=? group by uid").param(id)
            .query(rs->{while(rs.next()){net.put(rs.getString(1),rs.getLong(3));names.put(rs.getString(1),rs.getString(2));}return true;});
        List<Debt> debts=new ArrayList<>();
        while(!net.isEmpty()){
            String from=Collections.min(net.keySet(),Comparator.comparing(net::get));
            String to=Collections.max(net.keySet(),Comparator.comparing(net::get));
            long paid=Math.min(-net.get(from),net.get(to));
            if(paid==0)break;
            debts.add(new Debt(from,to,names.get(from),names.get(to),paid));
            net.put(from,net.get(from)+paid); net.put(to,net.get(to)-paid);
        }
        return debts;
    }
    @GetMapping
    public List<Debt> list(@PathVariable UUID id,@AuthenticationPrincipal Jwt u){
        if(!app.check(id,u).rules().expenses())throw new ResponseStatusException(FORBIDDEN);
        return calculate(id);
    }
    @Transactional
    @PostMapping
    public void settle(@PathVariable UUID id,@AuthenticationPrincipal Jwt u,@RequestBody Debt d){
        lock(db,id);
        if(!u.getSubject().equals(d.to)||!list(id,u).contains(d))throw new ResponseStatusException(CONFLICT);
        db.sql("insert into ledger(gid,uid,name,amount) values(?,?,?,?),(?,?,?,?)")
            .params(id,d.from,d.debtor,d.paise,id,d.to,d.creditor,-d.paise).update();
        app.post(id,u,"text","Received ₹"+BigDecimal.valueOf(d.paise,2)+" from "+d.debtor,"");
    }
    static void lock(JdbcClient db,UUID id){
        db.sql("select pg_advisory_xact_lock(hashtext(?))").param(id.toString()).query((rs,i)->true).single();
    }
}
