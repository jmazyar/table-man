package com.tablelane;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.*;
import javax.crypto.SecretKey;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.bind.MethodArgumentNotValidException;

@RestController
@RequestMapping("/api")
public class ApiController {
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final SecretKey key;
    private final BCryptPasswordEncoder bcrypt = new BCryptPasswordEncoder();
    private final SecureRandom random = new SecureRandom();
    private static final Set<String> CURRENCIES = Set.of("EUR", "USD", "GBP", "CHF", "CNY", "CAD", "AUD", "INR");
    public ApiController(JdbcTemplate db, ObjectMapper json, @Value("${JWT_SECRET:development-only-change-this-secret}") String secret) {
        this.db = db; this.json = json;
        this.key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
    }
    record Account(@NotBlank @Size(max=200) String email, @NotBlank @Size(min=8,max=72) String password, @Size(max=120) String name) {}
    record Settings(@NotBlank @Size(max=120) String name, @Min(1) @Max(500) int tablesCount, String currency) {}
    record Password(@NotBlank @Size(max=72) String password) {}
    record Item(@NotBlank @Size(max=120) String name, @Size(max=500) String description, @Min(0) @Max(10000000) int price) {}
    record Order(@Min(1) int tableNumber, @NotEmpty @Size(max=100) List<Integer> items) {}
    record Reservation(@NotBlank @Size(max=120) String guestName, @NotBlank @Size(min=3,max=200) String contact, @Min(1) @Max(50) int partySize, @NotNull @Future OffsetDateTime startsAt) {}
    record Status(@NotBlank String status) {}
    private ResponseStatusException fail(HttpStatus status, String message) { return new ResponseStatusException(status, message); }
    private Map<String,Object> one(String sql, Object... args) {
        var rows = db.queryForList(sql, args);
        if (rows.isEmpty()) throw fail(HttpStatus.NOT_FOUND, "Not found");
        return rows.get(0);
    }
    private int owner(String auth) {
        try {
            if (auth == null || !auth.startsWith("Bearer ")) throw new IllegalArgumentException();
            int id = Integer.parseInt(Jwts.parser().verifyWith(key).build().parseSignedClaims(auth.substring(7)).getPayload().getSubject());
            if (db.queryForObject("SELECT count(*) FROM owners WHERE id=?", Integer.class, id) != 1) throw new IllegalArgumentException();
            return id;
        } catch (Exception e) { throw fail(HttpStatus.UNAUTHORIZED, "Please sign in"); }
    }
    private String token(Object id) { return Jwts.builder().subject(id.toString()).expiration(Date.from(Instant.now().plusSeconds(604800))).signWith(key, Jwts.SIG.HS256).compact(); }
    private void validPassword(String password) { if (password.getBytes(StandardCharsets.UTF_8).length > 72) throw fail(HttpStatus.BAD_REQUEST,"Password must be at most 72 bytes"); }
    @ExceptionHandler(ResponseStatusException.class)
    public org.springframework.http.ResponseEntity<Map<String,String>> error(ResponseStatusException e) { return org.springframework.http.ResponseEntity.status(e.getStatusCode()).body(Map.of("detail", Objects.toString(e.getReason(), "Request failed"))); }
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public org.springframework.http.ResponseEntity<Map<String,String>> invalid(MethodArgumentNotValidException e) { return org.springframework.http.ResponseEntity.badRequest().body(Map.of("detail", "Please check the form")); }
    @PostMapping("/register") public Map<String,Object> register(@Valid @RequestBody Account a) {
        validPassword(a.password());
        if (a.name()==null || a.name().isBlank() || !a.email().contains("@")) throw fail(HttpStatus.BAD_REQUEST,"Enter a restaurant name and valid email");
        byte[] bytes = new byte[12]; random.nextBytes(bytes);
        try {
            var row=one("INSERT INTO owners (email,password,name,slug) VALUES (?,?,?,?) RETURNING id",a.email().trim().toLowerCase(Locale.ROOT),bcrypt.encode(a.password()),a.name().trim(),Base64.getUrlEncoder().withoutPadding().encodeToString(bytes));
            return Map.of("token",token(row.get("id")));
        } catch (DuplicateKeyException e) { throw fail(HttpStatus.CONFLICT,"Email already registered"); }
    }
    @PostMapping("/login") public Map<String,Object> login(@Valid @RequestBody Account a) {
        validPassword(a.password());
        var rows=db.queryForList("SELECT id,password FROM owners WHERE email=?",a.email().trim().toLowerCase(Locale.ROOT));
        if (rows.isEmpty() || !bcrypt.matches(a.password(),(String)rows.get(0).get("password"))) throw fail(HttpStatus.UNAUTHORIZED,"Incorrect email or password");
        return Map.of("token",token(rows.get(0).get("id")));
    }
    @GetMapping("/me") public Map<String,Object> me(@RequestHeader(value="Authorization",required=false) String auth) { return one("SELECT id,email,name,tables_count,slug,currency FROM owners WHERE id=?",owner(auth)); }
    @PutMapping("/me") public Map<String,Object> settings(@RequestHeader(value="Authorization",required=false) String auth,@Valid @RequestBody Settings s) {
        if (s.currency()!=null && !CURRENCIES.contains(s.currency())) throw fail(HttpStatus.BAD_REQUEST,"Unsupported currency");
        db.update("UPDATE owners SET name=?,tables_count=?,currency=COALESCE(?,currency) WHERE id=?",s.name(),s.tablesCount(),s.currency(),owner(auth)); return Map.of("ok",true);
    }
    @Transactional @DeleteMapping("/me") public Map<String,Object> delete(@RequestHeader(value="Authorization",required=false) String auth,@Valid @RequestBody Password p) {
        int id=owner(auth); var row=one("SELECT password FROM owners WHERE id=? FOR UPDATE",id);
        if (!bcrypt.matches(p.password(),(String)row.get("password"))) throw fail(HttpStatus.UNAUTHORIZED,"Incorrect password");
        db.update("DELETE FROM orders WHERE owner_id=?",id); db.update("DELETE FROM owners WHERE id=?",id); return Map.of("ok",true);
    }
    @GetMapping("/menu") public List<Map<String,Object>> menu(@RequestHeader(value="Authorization",required=false) String auth) { return db.queryForList("SELECT id,name,description,price FROM menu WHERE owner_id=? ORDER BY id",owner(auth)); }
    @PostMapping("/menu") public Map<String,Object> addMenu(@RequestHeader(value="Authorization",required=false) String auth,@Valid @RequestBody Item item) { return one("INSERT INTO menu(owner_id,name,description,price) VALUES (?,?,?,?) RETURNING id",owner(auth),item.name(),Objects.toString(item.description(),""),item.price()); }
    @DeleteMapping("/menu/{item}") public Map<String,Object> deleteMenu(@RequestHeader(value="Authorization",required=false) String auth,@PathVariable int item) { db.update("DELETE FROM menu WHERE id=? AND owner_id=?",item,owner(auth)); return Map.of("ok",true); }
    @GetMapping("/public/{slug}") public Map<String,Object> publicMenu(@PathVariable String slug) {
        var restaurant=one("SELECT id,name,tables_count,currency FROM owners WHERE slug=?",slug);
        var result=new LinkedHashMap<String,Object>(restaurant); result.remove("id"); result.put("menu",db.queryForList("SELECT id,name,description,price FROM menu WHERE owner_id=? ORDER BY id",restaurant.get("id"))); return result;
    }
    @Transactional @PostMapping("/public/{slug}/orders") public Map<String,Object> order(@PathVariable String slug,@Valid @RequestBody Order order) throws Exception {
        var restaurant=one("SELECT id,tables_count,currency FROM owners WHERE slug=? FOR UPDATE",slug);
        if (order.tableNumber()>(int)restaurant.get("tables_count")) throw fail(HttpStatus.NOT_FOUND,"Table not found");
        var items=new ArrayList<Map<String,Object>>(); int total=0;
        for (int id : order.items()) { var rows=db.queryForList("SELECT id,name,price FROM menu WHERE id=? AND owner_id=?",id,restaurant.get("id")); if(rows.isEmpty()) throw fail(HttpStatus.BAD_REQUEST,"Menu has changed, please refresh"); var item=rows.get(0); items.add(item); total+=(int)item.get("price"); }
        return one("INSERT INTO orders(owner_id,table_number,items,total,currency) VALUES (?,?,?::jsonb,?,?) RETURNING id",restaurant.get("id"),order.tableNumber(),json.writeValueAsString(items),total,restaurant.get("currency"));
    }
    @GetMapping("/orders") public List<Map<String,Object>> orders(@RequestHeader(value="Authorization",required=false) String auth) throws Exception {
        var rows=db.queryForList("SELECT * FROM orders WHERE owner_id=? ORDER BY id DESC LIMIT 200",owner(auth));
        for (var row : rows) row.put("items",json.readValue(row.get("items").toString(), List.class)); return rows;
    }
    @PutMapping("/orders/{id}") public Map<String,Object> orderStatus(@RequestHeader(value="Authorization",required=false) String auth,@PathVariable int id,@Valid @RequestBody Status status) {
        if (!Set.of("new","preparing","completed","cancelled").contains(status.status())) throw fail(HttpStatus.BAD_REQUEST,"Invalid status");
        db.update("UPDATE orders SET status=? WHERE id=? AND owner_id=?",status.status(),id,owner(auth)); return Map.of("ok",true);
    }
    @Transactional @PostMapping("/public/{slug}/reservations") public Map<String,Object> reserve(@PathVariable String slug,@Valid @RequestBody Reservation r) {
        var restaurant=one("SELECT id FROM owners WHERE slug=? FOR UPDATE",slug);
        return one("INSERT INTO reservations(owner_id,guest_name,contact,party_size,starts_at) VALUES (?,?,?,?,?) RETURNING id,status",restaurant.get("id"),r.guestName().trim(),r.contact().trim(),r.partySize(),r.startsAt());
    }
    @GetMapping("/reservations") public List<Map<String,Object>> reservations(@RequestHeader(value="Authorization",required=false) String auth) { return db.queryForList("SELECT * FROM reservations WHERE owner_id=? ORDER BY starts_at DESC LIMIT 200",owner(auth)); }
    @PutMapping("/reservations/{id}") public Map<String,Object> reservationStatus(@RequestHeader(value="Authorization",required=false) String auth,@PathVariable int id,@Valid @RequestBody Status status) {
        if (!Set.of("pending","confirmed","declined","cancelled").contains(status.status())) throw fail(HttpStatus.BAD_REQUEST,"Invalid status");
        if(db.update("UPDATE reservations SET status=? WHERE id=? AND owner_id=?",status.status(),id,owner(auth))==0) throw fail(HttpStatus.NOT_FOUND,"Reservation not found"); return Map.of("ok",true);
    }
}
