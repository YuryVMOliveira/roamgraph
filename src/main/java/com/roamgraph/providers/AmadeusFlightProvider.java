package com.roamgraph.providers;

import com.roamgraph.model.TransportMode;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class AmadeusFlightProvider implements TravelDataProvider {

    public record FlightOffer(
            String origin,
            String destination,
            String departIsoUtc,
            String arriveIsoUtc,
            long costCents,
            String currency,
            String carrier
    ) {
    }

    private static final Pattern TOKEN_PATTERN = Pattern.compile("\"access_token\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern SEGMENT_PATTERN = Pattern.compile("\\{[^{}]*\"departure\"[^{}]*\\}");
    private static final Pattern FIELD_PATTERN = Pattern.compile("\\\"([^\"]+)\\\"\\s*:\\s*\\\"([^\"]+)\\\"");
    private static final Pattern PRICE_PATTERN = Pattern.compile("\"price\"\\s*:\\s*\\{");
    private static final Pattern TOTAL_PATTERN = Pattern.compile("\"total\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern CURRENCY_PATTERN = Pattern.compile("\"currency\"\\s*:\\s*\"([^\"]+)\"");

    private final String clientId;
    private final String clientSecret;
    private final String baseUrl;
    private final HttpClient httpClient;
    private final AmadeusResponseCache offerCache;
    private String accessToken;

    public AmadeusFlightProvider() {
        this(System.getenv("AMADEUS_CLIENT_ID"), System.getenv("AMADEUS_CLIENT_SECRET"),
                System.getenv().getOrDefault("AMADEUS_BASE_URL", "https://test.api.amadeus.com"),
                HttpClient.newHttpClient());
    }

    AmadeusFlightProvider(String clientId, String clientSecret, String baseUrl, HttpClient httpClient) {
        this.clientId = clientId;
        this.clientSecret = clientSecret;
        this.baseUrl = baseUrl == null ? "" : baseUrl;
        this.httpClient = httpClient;
        long cacheMinutes;
        try {
            cacheMinutes = Long.parseLong(System.getenv().getOrDefault("AMADEUS_CACHE_MINUTES", "15"));
        } catch (NumberFormatException e) {
            cacheMinutes = 15L;
        }
        this.offerCache = new AmadeusResponseCache(Duration.ofMinutes(Math.max(1L, cacheMinutes)), 200);
    }

    @Override
    public String id() {
        return "amadeus";
    }

    @Override
    public String name() {
        return "Amadeus Voos";
    }

    @Override
    public String description() {
        return "API de voos; requer AMADEUS_CLIENT_ID e AMADEUS_CLIENT_SECRET.";
    }

    @Override
    public Set<TransportMode> transportModes() {
        return Set.of(TransportMode.FLIGHT);
    }

    @Override
    public boolean configured() {
        return hasText(clientId) && hasText(clientSecret);
    }

    @Override
    public boolean enabled() {
        return configured();
    }

    @Override
    public ProviderStatus status() {
        return new ProviderStatus(id(), name(), description(), List.copyOf(transportModes()), configured(), enabled());
    }

    public void clearOfferCache() {
        offerCache.clear();
    }

    public List<FlightOffer> search(String origin, String destination, String departureDate)
            throws IOException, InterruptedException {
        return search(origin, destination, departureDate, false);
    }

    public List<FlightOffer> search(String origin, String destination, String departureDate, boolean refresh)
            throws IOException, InterruptedException {
        if (!configured()) {
            throw new IllegalStateException("Amadeus addon is not configured");
        }

        if (refresh) {
            offerCache.clear();
        }

        var cachedOffers = offerCache.get(origin, destination, departureDate);
        if (cachedOffers.isPresent()) return cachedOffers.get();

        ensureToken();
        String query = "originLocationCode=" + encode(origin)
                + "&destinationLocationCode=" + encode(destination)
                + "&departureDate=" + encode(departureDate)
                + "&adults=1&currencyCode=BRL&max=20";
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl + "/v2/shopping/flight-offers?" + query))
                .header("Authorization", "Bearer " + accessToken)
                .header("Accept", "application/json")
                .GET()
                .build();
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() / 100 != 2) {
            throw new IOException("Amadeus flight search failed: HTTP " + response.statusCode());
        }
        List<FlightOffer> offers = parseOffers(response.body());
        offerCache.put(origin, destination, departureDate, offers);
        return offers;
    }

    private void ensureToken() throws IOException, InterruptedException {
        if (accessToken != null) {
            return;
        }
        String form = "grant_type=client_credentials"
                + "&client_id=" + encode(clientId)
                + "&client_secret=" + encode(clientSecret);
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl + "/v1/security/oauth2/token"))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(form))
                .build();
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() / 100 != 2) {
            throw new IOException("Amadeus authentication failed: HTTP " + response.statusCode());
        }
        Matcher matcher = TOKEN_PATTERN.matcher(response.body());
        if (!matcher.find()) {
            throw new IOException("Amadeus authentication response did not contain access_token");
        }
        accessToken = matcher.group(1);
    }

    public static List<FlightOffer> parseOffers(String json) {
        List<FlightOffer> offers = new ArrayList<>();
        int dataStart = json.indexOf("\"data\"");
        if (dataStart < 0) {
            return offers;
        }

        int objectStart = json.indexOf('{', dataStart);
        while (objectStart >= 0) {
            int end = findObjectEnd(json, objectStart);
            if (end < 0) break;
            String offerJson = json.substring(objectStart, end + 1);

            Matcher price = PRICE_PATTERN.matcher(offerJson);
            if (!price.find()) {
                objectStart = json.indexOf('{', end + 1);
                continue;
            }

            Matcher itinerary = Pattern.compile("\\\"segments\\\"\\s*:\\s*\\[([\\s\\S]*?)]").matcher(offerJson);
            if (!itinerary.find()) {
                objectStart = json.indexOf('{', end + 1);
                continue;
            }
            List<String> segmentTexts = extractNestedObjects(itinerary.group(1));

            if (!segmentTexts.isEmpty()) {
                String first = segmentTexts.getFirst();
                String last = segmentTexts.getLast();
                String origin = jsonStringField(first, "iataCode", "departure");
                String destination = jsonStringField(last, "iataCode", "arrival");
                String depart = nestedStringField(first, "departure", "at");
                String arrive = nestedStringField(last, "arrival", "at");
                String carrier = segmentCarrier(first);

                if (hasText(origin) && hasText(destination) && hasText(depart) && hasText(arrive)) {
                    Matcher total = TOTAL_PATTERN.matcher(offerJson);
                    Matcher currency = CURRENCY_PATTERN.matcher(offerJson);
                    if (total.find() && currency.find()) {
                        long cents = toCents(total.group(1));
                        offers.add(new FlightOffer(origin, destination, normalizeInstant(depart).toString(),
                                normalizeInstant(arrive).toString(), cents, currency.group(1), carrier));
                    }
                }
            }

            objectStart = json.indexOf('{', end + 1);
        }
        return offers;
    }

    private static List<String> extractNestedObjects(String json) {
        List<String> objects = new ArrayList<>();
        int start = json.indexOf('{');
        while (start >= 0) {
            int end = findObjectEnd(json, start);
            if (end < 0) break;
            objects.add(json.substring(start, end + 1));
            start = json.indexOf('{', end + 1);
        }
        return objects;
    }

    private static int findObjectEnd(String json, int start) {
        int depth = 0;
        boolean quoted = false;
        for (int i = start; i < json.length(); i++) {
            char c = json.charAt(i);
            if (c == '"' && (i == 0 || json.charAt(i - 1) != '\\')) quoted = !quoted;
            if (quoted) continue;
            if (c == '{') depth++;
            if (c == '}') {
                depth--;
                if (depth == 0) return i;
            }
        }
        return -1;
    }

    private static String nestedStringField(String segment, String section, String field) {
        int sectionStart = segment.indexOf("\"" + section + "\"");
        if (sectionStart < 0) return null;
        int sectionObject = segment.indexOf('{', sectionStart);
        int sectionEnd = findObjectEnd(segment, sectionObject);
        if (sectionObject < 0 || sectionEnd < 0) return null;
        Matcher matcher = Pattern.compile("\"" + Pattern.quote(field) + "\"\\s*:\\s*\"([^\"]+)\"")
                .matcher(segment.substring(sectionObject, sectionEnd + 1));
        return matcher.find() ? matcher.group(1) : null;
    }

    private static String jsonStringField(String segment, String field, String section) {
        String nested = nestedStringField(segment, section, field);
        return nested;
    }

    private static String segmentCarrier(String segment) {
        Matcher matcher = Pattern.compile("\"carrierCode\"\\s*:\\s*\"([^\"]+)\"").matcher(segment);
        return matcher.find() ? matcher.group(1) : "Amadeus";
    }

    private static Instant normalizeInstant(String value) {
        try {
            return Instant.parse(value);
        } catch (java.time.format.DateTimeParseException e) {
            if (value.matches(".*[+-]\\d\\d:\\d\\d$")) {
                return OffsetDateTime.parse(value).toInstant();
            }
            return Instant.parse(value + "Z");
        }
    }

    private static long toCents(String amount) {
        return new BigDecimal(amount).movePointRight(2).setScale(0, java.math.RoundingMode.HALF_UP).longValue();
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
