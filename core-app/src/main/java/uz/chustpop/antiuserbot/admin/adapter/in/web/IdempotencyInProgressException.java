package uz.chustpop.antiuserbot.admin.adapter.in.web;

import java.net.URI;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/** A request with the same {@code Idempotency-Key} is still being processed (409). */
class IdempotencyInProgressException extends ErrorResponseException {

    IdempotencyInProgressException() {
        super(HttpStatus.CONFLICT, problem(), null);
    }

    private static ProblemDetail problem() {
        ProblemDetail detail =
                ProblemDetail.forStatusAndDetail(
                        HttpStatus.CONFLICT,
                        "A request with this Idempotency-Key is still in progress; retry later");
        detail.setTitle("Conflict");
        detail.setType(URI.create("https://anti-userbot.local/problems/idempotency-in-progress"));
        return detail;
    }
}
