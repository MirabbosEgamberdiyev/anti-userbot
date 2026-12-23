package uz.chustpop.antiuserbot.admin.adapter.in.web;

import java.net.URI;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/**
 * The {@code Idempotency-Key} header is unusable (too long or control characters): 400. Checked in
 * the controller, before the persistence adapter, whose exceptions Spring would translate into a
 * generic 500.
 */
class InvalidIdempotencyKeyException extends ErrorResponseException {

    static final int MAX_LENGTH = 128;

    InvalidIdempotencyKeyException() {
        super(HttpStatus.BAD_REQUEST, problem(), null);
    }

    /** Throws for an unusable key; a missing key is allowed (no idempotency). */
    static void requireValid(String key) {
        if (key == null || key.isBlank()) {
            return;
        }
        if (key.length() > MAX_LENGTH || !key.chars().allMatch(c -> c > 0x20 && c < 0x7f)) {
            throw new InvalidIdempotencyKeyException();
        }
    }

    private static ProblemDetail problem() {
        ProblemDetail detail =
                ProblemDetail.forStatusAndDetail(
                        HttpStatus.BAD_REQUEST,
                        "Idempotency-Key must be 1-" + MAX_LENGTH + " printable ASCII characters");
        detail.setTitle("Bad Request");
        detail.setType(URI.create("https://anti-userbot.local/problems/invalid-idempotency-key"));
        return detail;
    }
}
