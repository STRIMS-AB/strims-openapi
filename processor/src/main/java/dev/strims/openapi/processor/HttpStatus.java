package dev.strims.openapi.processor;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** HTTP status codes by enum constant name (Spring {@code HttpStatus}, JAX-RS {@code Response.Status}), and reason phrases. */
final class HttpStatus {

    private static final Map<String, Integer> BY_NAME = new HashMap<>();
    private static final Map<Integer, String> REASONS = new HashMap<>();

    static {
        add(100, "CONTINUE");
        add(101, "SWITCHING_PROTOCOLS");
        add(102, "PROCESSING");
        add(103, "EARLY_HINTS");
        add(200, "OK");
        add(201, "CREATED");
        add(202, "ACCEPTED");
        add(203, "NON_AUTHORITATIVE_INFORMATION");
        add(204, "NO_CONTENT");
        add(205, "RESET_CONTENT");
        add(206, "PARTIAL_CONTENT");
        add(207, "MULTI_STATUS");
        add(208, "ALREADY_REPORTED");
        add(226, "IM_USED");
        add(300, "MULTIPLE_CHOICES");
        add(301, "MOVED_PERMANENTLY");
        add(302, "FOUND");
        add(303, "SEE_OTHER");
        add(304, "NOT_MODIFIED");
        add(307, "TEMPORARY_REDIRECT");
        add(308, "PERMANENT_REDIRECT");
        add(400, "BAD_REQUEST");
        add(401, "UNAUTHORIZED");
        add(402, "PAYMENT_REQUIRED");
        add(403, "FORBIDDEN");
        add(404, "NOT_FOUND");
        add(405, "METHOD_NOT_ALLOWED");
        add(406, "NOT_ACCEPTABLE");
        add(407, "PROXY_AUTHENTICATION_REQUIRED");
        add(408, "REQUEST_TIMEOUT");
        add(409, "CONFLICT");
        add(410, "GONE");
        add(411, "LENGTH_REQUIRED");
        add(412, "PRECONDITION_FAILED");
        add(413, "CONTENT_TOO_LARGE");
        alias(413, "PAYLOAD_TOO_LARGE");
        alias(413, "REQUEST_ENTITY_TOO_LARGE");
        add(414, "URI_TOO_LONG");
        alias(414, "REQUEST_URI_TOO_LONG");
        add(415, "UNSUPPORTED_MEDIA_TYPE");
        add(416, "REQUESTED_RANGE_NOT_SATISFIABLE");
        add(417, "EXPECTATION_FAILED");
        add(418, "I_AM_A_TEAPOT");
        add(421, "MISDIRECTED_REQUEST");
        add(422, "UNPROCESSABLE_CONTENT");
        alias(422, "UNPROCESSABLE_ENTITY");
        add(423, "LOCKED");
        add(424, "FAILED_DEPENDENCY");
        add(425, "TOO_EARLY");
        add(426, "UPGRADE_REQUIRED");
        add(428, "PRECONDITION_REQUIRED");
        add(429, "TOO_MANY_REQUESTS");
        add(431, "REQUEST_HEADER_FIELDS_TOO_LARGE");
        add(451, "UNAVAILABLE_FOR_LEGAL_REASONS");
        add(500, "INTERNAL_SERVER_ERROR");
        add(501, "NOT_IMPLEMENTED");
        add(502, "BAD_GATEWAY");
        add(503, "SERVICE_UNAVAILABLE");
        add(504, "GATEWAY_TIMEOUT");
        add(505, "HTTP_VERSION_NOT_SUPPORTED");
        add(506, "VARIANT_ALSO_NEGOTIATES");
        add(507, "INSUFFICIENT_STORAGE");
        add(508, "LOOP_DETECTED");
        add(510, "NOT_EXTENDED");
        add(511, "NETWORK_AUTHENTICATION_REQUIRED");
        REASONS.put(200, "OK");
        REASONS.put(203, "Non-Authoritative Information");
        REASONS.put(226, "IM Used");
        REASONS.put(414, "URI Too Long");
        REASONS.put(418, "I'm a teapot");
        REASONS.put(505, "HTTP Version Not Supported");
    }

    private HttpStatus() {
    }

    private static void add(int code, String name) {
        alias(code, name);
        StringBuilder reason = new StringBuilder();
        for (String word : name.split("_")) {
            if (reason.length() > 0) {
                reason.append(' ');
            }
            reason.append(word.charAt(0)).append(word.substring(1).toLowerCase(Locale.ROOT));
        }
        REASONS.put(code, reason.toString());
    }

    private static void alias(int code, String name) {
        BY_NAME.put(name, code);
    }

    /** The status code for an enum constant name such as {@code NOT_FOUND}, or null. */
    static Integer code(String name) {
        return name == null ? null : BY_NAME.get(name);
    }

    static String reason(String code) {
        try {
            return REASONS.getOrDefault(Integer.parseInt(code), "Response");
        } catch (NumberFormatException e) {
            return "Response";
        }
    }
}
