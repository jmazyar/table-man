package com.tableman;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.nio.charset.StandardCharsets;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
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
    private static final Set<String> CURRENCIES = Set.of("EUR", "USD", "GBP", "CHF", "CNY", "CAD", "AUD", "INR", "HKD", "SGD");
    public ApiController(JdbcTemplate db, ObjectMapper json, @Value("${JWT_SECRET:development-only-change-this-secret}") String secret) {
        this.db = db; this.json = json;
        this.key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
    }
    record Account(@NotBlank @Size(max=200) String email, @NotBlank @Size(min=8,max=72) String password, @Size(max=120) String name) {}
    record Settings(@NotBlank @Size(max=120) String name, @Min(1) @Max(500) int tablesCount, String currency, Boolean deliveryEnabled, @Size(max=2048) String googleReviewUrl, String countryCode, Boolean acceptCash, Boolean acceptCard, @Size(max=20) List<@NotBlank String> selectedProviders) {}
    record Design(@NotBlank @Pattern(regexp="^#[0-9a-fA-F]{6}$") String heroColor, @NotBlank @Size(max=200) String heroMessage, @Pattern(regexp="^(garden|terracotta|midnight|bistro|citrus|berry|coastal|olive|saffron|plum|slate|rose)$") String heroStyle) {}
    record Password(@NotBlank @Size(max=72) String password) {}
    record Item(@NotBlank @Size(max=120) String name, @Size(max=500) String description,
            @Min(0) @Max(10000000) int price, @Size(max=100) String category,
            @Size(max=500) String allergens, Boolean available) {}
    record Order(@Min(1) Integer tableNumber, @NotEmpty @Size(max=100) List<Integer> items,
            String fulfillment, @Size(max=120) String deliveryName, @Size(max=60) String deliveryPhone,
            @Size(max=500) String deliveryAddress, String paymentMethod) {}
    record Reservation(@NotBlank @Size(max=120) String guestName, @NotBlank @Size(min=3,max=200) String contact, @Min(1) @Max(50) int partySize, @NotNull @Future OffsetDateTime startsAt) {}
    record Status(@NotBlank String status) {}
    record ServiceRequest(@Min(1) int tableNumber, @NotBlank String requestType) {}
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
    record Provider(String id, String name, String type, String website) {}
    private static final Set<String> STRIPE_COUNTRIES = Set.of(
            "AU","AT","BE","BR","BG","CA","HR","CY","CZ","DK","EE","FI","FR","DE","GI","GR",
            "HK","HU","IE","IT","JP","LV","LI","LT","LU","MY","MT","MX","NL","NZ","NO",
            "PL","PT","RO","SG","SK","SI","ES","SE","CH","TH","AE","GB","US");

    private List<Provider> availableProviders(String country) {
        var providers = new ArrayList<Provider>();
        if (STRIPE_COUNTRIES.contains(country))
            providers.add(new Provider("stripe", "Stripe", "payment", "https://stripe.com/global"));
        if (country.equals("DE")) {
            providers.add(new Provider("paypal", "PayPal", "payment", "https://www.paypal.com/de/business"));
            providers.add(new Provider("lieferando", "Lieferando", "delivery", "https://www.lieferando.de/partner/anmelden/"));
            providers.add(new Provider("uber_eats", "Uber Eats", "delivery", "https://merchants.ubereats.com/de/de/business/restaurants/"));
            providers.add(new Provider("wolt", "Wolt", "delivery", "https://explore.wolt.com/en/aut/contact"));
        }
        if (Set.of("US", "GB", "CA", "AU", "ES", "CH").contains(country))
            providers.add(new Provider("uber_eats", "Uber Eats", "delivery", "https://merchants.ubereats.com/"));
        if (Set.of("US", "CA", "AU").contains(country))
            providers.add(new Provider("doordash", "DoorDash", "delivery", "https://get.doordash.com/"));
        if (country.equals("GB"))
            providers.add(new Provider("just_eat", "Just Eat", "delivery", "https://restaurants.just-eat.co.uk/"));
        if (country.equals("ES"))
            providers.add(new Provider("glovo", "Glovo", "delivery", "https://sell.glovoapp.com/"));
        if (country.equals("CH"))
            providers.add(new Provider("just_eat_ch", "Just Eat", "delivery", "https://www.just-eat.ch/"));
        if (Set.of("HK", "SG").contains(country))
            providers.add(new Provider("foodpanda", "foodpanda", "delivery", country.equals("HK") ? "https://www.foodpanda.hk/" : "https://partner.foodpanda.sg/"));
        if (country.equals("SG"))
            providers.add(new Provider("grabfood", "GrabFood", "delivery", "https://www.grab.com/sg/merchant/food/"));
        if (country.equals("CN")) {
            providers.add(new Provider("wechat_pay", "WeChat Pay", "payment", "https://pay.wechatpay.cn/"));
            providers.add(new Provider("alipay", "Alipay", "payment", "https://b.alipay.com/"));
            providers.add(new Provider("meituan", "Meituan Waimai", "delivery", "https://kd.meituan.com/"));
            providers.add(new Provider("eleme", "Ele.me", "delivery", "https://www.ele.me/"));
        }
        return providers;
    }

    @GetMapping("/providers")
    public Map<String,Object> providers(@RequestHeader(value="Authorization",required=false) String auth,
            @RequestParam String country) {
        int ownerId = owner(auth);
        if (!country.isEmpty() && !Arrays.asList(Locale.getISOCountries()).contains(country))
            throw fail(HttpStatus.BAD_REQUEST, "Select a valid country");
        var selected = db.queryForList("SELECT provider_id FROM restaurant_provider_preferences WHERE owner_id=? AND country_code=? ORDER BY provider_id", String.class, ownerId, country);
        return Map.of("providers", availableProviders(country), "selected", selected);
    }

    @GetMapping("/countries")
    public List<Map<String,String>> countries() {
        return Arrays.stream(Locale.getISOCountries()).map(code -> Map.of("code", code, "name", new Locale.Builder().setRegion(code).build().getDisplayCountry(Locale.ENGLISH)))
                .sorted(Comparator.comparing(entry -> entry.get("name"))).toList();
    }
    @GetMapping("/provider-countries")
    public List<Map<String,String>> providerCountries() {
        return countries().stream().filter(country -> {
            var providers = availableProviders(country.get("code"));
            return providers.stream().anyMatch(provider -> provider.type().equals("payment"))
                    && providers.stream().anyMatch(provider -> provider.type().equals("delivery"));
        }).toList();
    }
    @GetMapping("/me") public Map<String,Object> me(@RequestHeader(value="Authorization",required=false) String auth) { return one("SELECT id,email,name,tables_count,slug,currency,delivery_enabled,google_review_url,country_code,accept_cash,accept_card,hero_color,hero_message,hero_style,CASE WHEN hero_image IS NOT NULL THEN '/api/public/' || slug || '/hero?v=' || md5(hero_image) END AS hero_image_url FROM owners WHERE id=?",owner(auth)); }
    @Transactional @PutMapping("/me") public Map<String,Object> settings(@RequestHeader(value="Authorization",required=false) String auth,@Valid @RequestBody Settings s) {
        int ownerId = owner(auth);
        var current = one("SELECT country_code FROM owners WHERE id=? FOR UPDATE", ownerId);
        String country = s.countryCode() != null ? s.countryCode() : Objects.toString(current.get("country_code"), "");
        if (s.selectedProviders() != null) {
            Set<String> allowed = new HashSet<>();
            for (var provider : availableProviders(country)) allowed.add(provider.id());
            if (!allowed.containsAll(s.selectedProviders()) || new HashSet<>(s.selectedProviders()).size() != s.selectedProviders().size())
                throw fail(HttpStatus.BAD_REQUEST, "Invalid providers for the selected country");
            if (country.isEmpty() && !s.selectedProviders().isEmpty())
                throw fail(HttpStatus.BAD_REQUEST, "Select a country first");
        }
        if (s.currency()!=null && !CURRENCIES.contains(s.currency())) throw fail(HttpStatus.BAD_REQUEST,"Unsupported currency");
        if (s.countryCode() != null && !s.countryCode().isEmpty() && !Arrays.asList(Locale.getISOCountries()).contains(s.countryCode()))
            throw fail(HttpStatus.BAD_REQUEST, "Select a valid country");
        String reviewUrl = s.googleReviewUrl();
        if (reviewUrl != null && !reviewUrl.isBlank()) {
            try {
                URI uri = URI.create(reviewUrl.trim());
                String host = Objects.toString(uri.getHost(), "").toLowerCase(Locale.ROOT);
                if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getUserInfo() != null || uri.getPort() != -1 ||
                        !(host.equals("google.com") || host.endsWith(".google.com") || host.equals("g.page") || host.equals("maps.app.goo.gl")))
                    throw new IllegalArgumentException();
                reviewUrl = uri.toASCIIString();
            } catch (IllegalArgumentException e) { throw fail(HttpStatus.BAD_REQUEST, "Enter a valid HTTPS Google review link"); }
        } else if (reviewUrl != null) reviewUrl = "";
        db.update("UPDATE owners SET name=?,tables_count=?,currency=COALESCE(?,currency),delivery_enabled=COALESCE(?,delivery_enabled),google_review_url=CASE WHEN CAST(? AS text) IS NULL THEN google_review_url ELSE NULLIF(CAST(? AS text),'') END,country_code=CASE WHEN CAST(? AS text) IS NULL THEN country_code ELSE NULLIF(CAST(? AS text),'') END,accept_cash=COALESCE(?,accept_cash),accept_card=COALESCE(?,accept_card) WHERE id=?",s.name(),s.tablesCount(),s.currency(),s.deliveryEnabled(),reviewUrl,reviewUrl,s.countryCode(),s.countryCode(),s.acceptCash(),s.acceptCard(),ownerId);
        if (s.selectedProviders() != null && !country.isEmpty()) {
            db.update("DELETE FROM restaurant_provider_preferences WHERE owner_id=? AND country_code=?", ownerId, country);
            for (String provider : s.selectedProviders())
                db.update("INSERT INTO restaurant_provider_preferences(owner_id,country_code,provider_id) VALUES (?,?,?)", ownerId, country, provider);
        }
        return Map.of("ok",true);
    }
    @Transactional @DeleteMapping("/me") public Map<String,Object> delete(@RequestHeader(value="Authorization",required=false) String auth,@Valid @RequestBody Password p) {
        int id=owner(auth); var row=one("SELECT password FROM owners WHERE id=? FOR UPDATE",id);
        if (!bcrypt.matches(p.password(),(String)row.get("password"))) throw fail(HttpStatus.UNAUTHORIZED,"Incorrect password");
        db.update("DELETE FROM orders WHERE owner_id=?",id); db.update("DELETE FROM owners WHERE id=?",id); return Map.of("ok",true);
    }
    @GetMapping("/menu") public List<Map<String,Object>> menu(@RequestHeader(value="Authorization",required=false) String auth) { return db.queryForList("SELECT id,name,description,price,category,allergens,available,CASE WHEN photo IS NOT NULL THEN '/api/public/' || (SELECT slug FROM owners WHERE id=menu.owner_id) || '/menu/' || id || '/photo?v=' || md5(photo) END AS photo_url FROM menu WHERE owner_id=? ORDER BY id",owner(auth)); }
    @PostMapping(value="/menu", consumes=MediaType.APPLICATION_JSON_VALUE) public Map<String,Object> addMenu(@RequestHeader(value="Authorization",required=false) String auth,@Valid @RequestBody Item item) { return one("INSERT INTO menu(owner_id,name,description,price,category,allergens,available) VALUES (?,?,?,?,?,?,?) RETURNING id",owner(auth),item.name(),Objects.toString(item.description(),""),item.price(),Objects.toString(item.category(),""),Objects.toString(item.allergens(),""),item.available()==null || item.available()); }
    private record Photo(byte[] bytes, String contentType) {}

    private Photo readPhoto(MultipartFile file) throws IOException {
        if (file.isEmpty() || file.getSize() > 5_000_000) throw fail(HttpStatus.BAD_REQUEST, "Choose a JPEG or PNG image under 5 MB");
        byte[] bytes = file.getBytes();
        try (var stream = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(stream);
            if (!readers.hasNext()) throw fail(HttpStatus.BAD_REQUEST, "Choose a valid JPEG or PNG image");
            ImageReader reader = readers.next();
            try {
                reader.setInput(stream, true, true);
                String format = reader.getFormatName().toLowerCase(Locale.ROOT);
                if (!format.equals("jpeg") && !format.equals("png")) throw fail(HttpStatus.BAD_REQUEST, "Choose a JPEG or PNG image");
                int width = reader.getWidth(0), height = reader.getHeight(0);
                if (width < 1 || height < 1 || (long) width * height > 25000000) throw fail(HttpStatus.BAD_REQUEST, "Image dimensions are too large");
                if (reader.read(0) == null) throw fail(HttpStatus.BAD_REQUEST, "Choose a valid image");
                return new Photo(bytes, format.equals("png") ? "image/png" : "image/jpeg");
            } finally { reader.dispose(); }
        } catch (IOException e) { throw fail(HttpStatus.BAD_REQUEST, "Choose a valid JPEG or PNG image"); }
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<Map<String,String>> uploadTooLarge() {
        return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE).body(Map.of("detail", "Image must be under 5 MB"));
    }

    @PutMapping("/design") public Map<String,Object> design(@RequestHeader(value="Authorization",required=false) String auth, @Valid @RequestBody Design design) {
        db.update("UPDATE owners SET hero_color=?,hero_message=?,hero_style=COALESCE(?,hero_style) WHERE id=?", design.heroColor(), design.heroMessage().trim(), design.heroStyle(), owner(auth));
        return Map.of("ok", true);
    }
    @PutMapping(value="/design/image", consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    public Map<String,Object> heroUpload(@RequestHeader(value="Authorization",required=false) String auth, @RequestPart("photo") MultipartFile file) throws IOException {
        int ownerId = owner(auth); Photo photo = readPhoto(file);
        db.update("UPDATE owners SET hero_image=?,hero_image_type=? WHERE id=?", photo.bytes(), photo.contentType(), ownerId);
        return Map.of("ok", true);
    }
    @DeleteMapping("/design/image") public Map<String,Object> heroDelete(@RequestHeader(value="Authorization",required=false) String auth) {
        db.update("UPDATE owners SET hero_image=NULL,hero_image_type=NULL WHERE id=?", owner(auth)); return Map.of("ok", true);
    }
    @GetMapping("/public/{slug}/hero") public ResponseEntity<byte[]> hero(@PathVariable String slug) {
        var image = one("SELECT hero_image,hero_image_type FROM owners WHERE slug=? AND hero_image IS NOT NULL", slug);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType((String)image.get("hero_image_type"))).header("Cache-Control", "no-cache").body((byte[])image.get("hero_image"));
    }

    @PostMapping(value="/menu", consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    public Map<String,Object> addMenuWithPhoto(@RequestHeader(value="Authorization",required=false) String auth,
            @Valid @RequestPart("item") Item item, @RequestPart(value="photo",required=false) MultipartFile file) throws IOException {
        int ownerId = owner(auth);
        Photo photo = file == null || file.isEmpty() ? null : readPhoto(file);
        return one("INSERT INTO menu(owner_id,name,description,price,category,allergens,available,photo,photo_type) VALUES (?,?,?,?,?,?,?,?,?) RETURNING id",
                ownerId, item.name(), Objects.toString(item.description(),""), item.price(),
                Objects.toString(item.category(),""), Objects.toString(item.allergens(),""), item.available()==null || item.available(),
                photo == null ? null : photo.bytes(), photo == null ? null : photo.contentType());
    }

    @PutMapping(value="/menu/{item}/photo", consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    public Map<String,Object> updateMenuPhoto(@RequestHeader(value="Authorization",required=false) String auth,
            @PathVariable int item, @RequestPart("photo") MultipartFile file) throws IOException {
        int ownerId = owner(auth);
        Photo photo = readPhoto(file);
        if (db.update("UPDATE menu SET photo=?,photo_type=? WHERE id=? AND owner_id=?", photo.bytes(), photo.contentType(), item, ownerId) == 0)
            throw fail(HttpStatus.NOT_FOUND, "Menu item not found");
        return Map.of("ok", true);
    }

    @GetMapping("/public/{slug}/menu/{item}/photo")
    public ResponseEntity<byte[]> menuPhoto(@PathVariable String slug, @PathVariable int item) {
        var photo = one("SELECT menu.photo,menu.photo_type FROM menu JOIN owners ON menu.owner_id=owners.id WHERE owners.slug=? AND menu.id=? AND menu.photo IS NOT NULL", slug, item);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType((String) photo.get("photo_type")))
                .header("Cache-Control", "no-cache").body((byte[]) photo.get("photo"));
    }

    @PutMapping("/menu/{id}")
    public Map<String,Object> updateMenuItem(@RequestHeader(value="Authorization",required=false) String auth,
            @PathVariable int id, @Valid @RequestBody Item item) {
        int updated = db.update("UPDATE menu SET name=?,description=?,price=?,category=?,allergens=?,available=COALESCE(?,available) WHERE id=? AND owner_id=?",
                item.name(), Objects.toString(item.description(), ""), item.price(),
                Objects.toString(item.category(), ""), Objects.toString(item.allergens(), ""), item.available(), id, owner(auth));
        if (updated == 0) throw fail(HttpStatus.NOT_FOUND, "Menu item not found");
        return Map.of("ok", true);
    }

    @DeleteMapping("/menu/{item}") public Map<String,Object> deleteMenu(@RequestHeader(value="Authorization",required=false) String auth,@PathVariable int item) { db.update("DELETE FROM menu WHERE id=? AND owner_id=?",item,owner(auth)); return Map.of("ok",true); }
    @GetMapping("/public/{slug}") public Map<String,Object> publicMenu(@PathVariable String slug) {
        var restaurant=one("SELECT id,name,tables_count,currency,delivery_enabled,google_review_url,country_code,accept_cash,accept_card,hero_color,hero_message,hero_style,CASE WHEN hero_image IS NOT NULL THEN '/api/public/' || slug || '/hero?v=' || md5(hero_image) END AS hero_image_url FROM owners WHERE slug=?",slug);
        var result=new LinkedHashMap<String,Object>(restaurant); result.remove("id"); result.put("menu",db.queryForList("SELECT id,name,description,price,category,allergens,available,CASE WHEN photo IS NOT NULL THEN '/api/public/' || (SELECT slug FROM owners WHERE id=menu.owner_id) || '/menu/' || id || '/photo?v=' || md5(photo) END AS photo_url FROM menu WHERE owner_id=? ORDER BY id",restaurant.get("id"))); return result;
    }
    @Transactional @PostMapping("/public/{slug}/orders") public Map<String,Object> order(@PathVariable String slug,@Valid @RequestBody Order order) throws Exception {
        var restaurant=one("SELECT id,tables_count,currency,delivery_enabled,accept_cash,accept_card FROM owners WHERE slug=? FOR UPDATE",slug);
        if (order.tableNumber()!=null && order.tableNumber()>(int)restaurant.get("tables_count")) throw fail(HttpStatus.NOT_FOUND,"Table not found");
        String fulfillment = order.tableNumber()!=null ? "table" : Objects.toString(order.fulfillment(), "takeaway");
        if (!Set.of("table", "eat_in", "takeaway", "delivery").contains(fulfillment) || (fulfillment.equals("table") && order.tableNumber()==null) || (order.tableNumber()!=null && order.fulfillment()!=null && !order.fulfillment().equals("table")))
            throw fail(HttpStatus.BAD_REQUEST,"Invalid order type");
        if (fulfillment.equals("delivery") && !Boolean.TRUE.equals(restaurant.get("delivery_enabled"))) throw fail(HttpStatus.BAD_REQUEST,"Delivery is not available");
        if (fulfillment.equals("delivery") && (order.deliveryName()==null || order.deliveryName().isBlank() || order.deliveryPhone()==null || order.deliveryPhone().isBlank() || order.deliveryAddress()==null || order.deliveryAddress().isBlank()))
            throw fail(HttpStatus.BAD_REQUEST,"Enter a name, phone number and delivery address");
        String paymentMethod = order.paymentMethod();
        if (paymentMethod != null && !(paymentMethod.equals("cash") || paymentMethod.equals("card")))
            throw fail(HttpStatus.BAD_REQUEST, "Invalid payment method");
        if (paymentMethod != null && !Boolean.TRUE.equals(restaurant.get(paymentMethod.equals("cash") ? "accept_cash" : "accept_card")))
            throw fail(HttpStatus.BAD_REQUEST, "This payment method is not available");
        var items=new ArrayList<Map<String,Object>>(); int total=0;
        for (int id : order.items()) { var rows=db.queryForList("SELECT id,name,price FROM menu WHERE id=? AND owner_id=? AND available=TRUE",id,restaurant.get("id")); if(rows.isEmpty()) throw fail(HttpStatus.BAD_REQUEST,"Menu has changed, please refresh"); var item=rows.get(0); items.add(item); total+=(int)item.get("price"); }
        return one("INSERT INTO orders(owner_id,table_number,items,total,currency,fulfillment,delivery_name,delivery_phone,delivery_address,payment_method) VALUES (?,?,?::jsonb,?,?,?,?,?,?,?) RETURNING id",restaurant.get("id"),order.tableNumber(),json.writeValueAsString(items),total,restaurant.get("currency"),fulfillment,fulfillment.equals("delivery") ? order.deliveryName().trim() : null,fulfillment.equals("delivery") ? order.deliveryPhone().trim() : null,fulfillment.equals("delivery") ? order.deliveryAddress().trim() : null,paymentMethod);
    }
    @GetMapping("/orders") public List<Map<String,Object>> orders(@RequestHeader(value="Authorization",required=false) String auth,
            @RequestParam(value="active", defaultValue="false") boolean active) throws Exception {
        int ownerId = owner(auth);
        var rows = active
                ? db.queryForList("SELECT * FROM orders WHERE owner_id=? AND status IN ('new','accepted','preparing','ready') ORDER BY id", ownerId)
                : db.queryForList("SELECT * FROM orders WHERE owner_id=? ORDER BY id DESC LIMIT 200", ownerId);
        for (var row : rows) row.put("items",json.readValue(row.get("items").toString(), List.class)); return rows;
    }
    @PutMapping("/orders/{id}") public Map<String,Object> orderStatus(@RequestHeader(value="Authorization",required=false) String auth,@PathVariable int id,@Valid @RequestBody Status status) {
        if (!Set.of("new","accepted","preparing","ready","completed","cancelled").contains(status.status())) throw fail(HttpStatus.BAD_REQUEST,"Invalid status");
        db.update("UPDATE orders SET status=? WHERE id=? AND owner_id=?",status.status(),id,owner(auth)); return Map.of("ok",true);
    }
    @Transactional @PostMapping("/public/{slug}/requests")
    public Map<String,Object> requestService(@PathVariable String slug, @Valid @RequestBody ServiceRequest request) {
        if (!Set.of("assistance", "water", "bill").contains(request.requestType()))
            throw fail(HttpStatus.BAD_REQUEST, "Invalid request type");
        var restaurant = one("SELECT id,tables_count FROM owners WHERE slug=? FOR UPDATE", slug);
        if (request.tableNumber() > (int) restaurant.get("tables_count"))
            throw fail(HttpStatus.NOT_FOUND, "Table not found");
        return one("INSERT INTO service_requests(owner_id,table_number,request_type) VALUES (?,?,?) RETURNING id,status",
                restaurant.get("id"), request.tableNumber(), request.requestType());
    }

    @GetMapping("/tables")
    public List<Map<String,Object>> tables(@RequestHeader(value="Authorization",required=false) String auth) {
        int ownerId = owner(auth);
        return db.queryForList("""
            SELECT n.table_number, COALESCE(t.status, 'available') AS status,
                   (SELECT COUNT(*) FROM orders o WHERE o.owner_id=? AND o.table_number=n.table_number
                    AND o.status IN ('new','accepted','preparing','ready')) AS active_orders,
                   (SELECT COUNT(*) FROM service_requests r WHERE r.owner_id=? AND r.table_number=n.table_number
                    AND r.status='new') AS open_requests
            FROM owners owner_row
            CROSS JOIN LATERAL generate_series(1,owner_row.tables_count) AS n(table_number)
            LEFT JOIN restaurant_tables t ON t.owner_id=owner_row.id AND t.table_number=n.table_number
            WHERE owner_row.id=? ORDER BY n.table_number
            """, ownerId, ownerId, ownerId);
    }

    @Transactional @PutMapping("/tables/{number}")
    public Map<String,Object> tableStatus(@RequestHeader(value="Authorization",required=false) String auth,
            @PathVariable int number, @Valid @RequestBody Status status) {
        if (!Set.of("available", "occupied", "reserved", "cleaning").contains(status.status()))
            throw fail(HttpStatus.BAD_REQUEST, "Invalid table status");
        int ownerId = owner(auth);
        var restaurant = one("SELECT tables_count FROM owners WHERE id=? FOR UPDATE", ownerId);
        if (number < 1 || number > (int) restaurant.get("tables_count"))
            throw fail(HttpStatus.NOT_FOUND, "Table not found");
        db.update("INSERT INTO restaurant_tables(owner_id,table_number,status) VALUES (?,?,?) ON CONFLICT (owner_id,table_number) DO UPDATE SET status=EXCLUDED.status", ownerId, number, status.status());
        return Map.of("ok", true);
    }

    @GetMapping("/requests")
    public List<Map<String,Object>> requests(@RequestHeader(value="Authorization",required=false) String auth,
            @RequestParam(value="active", defaultValue="false") boolean active) {
        int ownerId = owner(auth);
        return active
                ? db.queryForList("SELECT * FROM service_requests WHERE owner_id=? AND status='new' ORDER BY id", ownerId)
                : db.queryForList("SELECT * FROM service_requests WHERE owner_id=? ORDER BY id DESC LIMIT 200", ownerId);
    }

    @PutMapping("/requests/{id}")
    public Map<String,Object> requestStatus(@RequestHeader(value="Authorization",required=false) String auth,
            @PathVariable int id, @Valid @RequestBody Status status) {
        if (!Set.of("new", "completed").contains(status.status()))
            throw fail(HttpStatus.BAD_REQUEST, "Invalid status");
        if (db.update("UPDATE service_requests SET status=? WHERE id=? AND owner_id=?", status.status(), id, owner(auth)) == 0)
            throw fail(HttpStatus.NOT_FOUND, "Request not found");
        return Map.of("ok", true);
    }

    @GetMapping("/reports")
    public List<Map<String,Object>> reports(@RequestHeader(value="Authorization",required=false) String auth) {
        return db.queryForList("SELECT currency, COUNT(*) AS order_count, COALESCE(SUM(total),0) AS total FROM orders WHERE owner_id=? AND status='completed' GROUP BY currency ORDER BY currency", owner(auth));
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
