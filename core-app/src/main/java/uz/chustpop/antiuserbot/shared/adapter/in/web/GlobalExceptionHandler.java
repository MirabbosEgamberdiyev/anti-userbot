package uz.chustpop.antiuserbot.shared.adapter.in.web;

import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.validation.FieldError;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import uz.chustpop.antiuserbot.shared.domain.DomainException;
import uz.chustpop.antiuserbot.shared.domain.LogSanitizer;

/**
 * Translates exceptions into RFC 9457 ProblemDetail responses without leaking stack traces or PII.
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);
    private static final Pattern INTERNAL_NAME =
            Pattern.compile("\\b(?:uz|java|javax|jakarta|org|com)\\.[a-z0-9_]+\\.[A-Za-z0-9_.$]+");

    @ExceptionHandler(DomainException.class)
    public ResponseEntity<ProblemDetail> handleDomainException(
            DomainException ex, HttpServletRequest request) {
        HttpStatus status = resolveStatus(ex);
        ProblemDetail detail = ProblemDetail.forStatusAndDetail(status, safeMessage(ex));
        detail.setType(
                URI.create("https://anti-userbot.local/problems/" + ex.getClass().getSimpleName()));
        detail.setTitle(status.getReasonPhrase());
        detail.setInstance(URI.create(request.getRequestURI()));
        detail.setProperty("traceId", currentTraceId());
        log.warn("Domain error [{}]: {}", ex.getClass().getSimpleName(), safeMessage(ex));
        return ResponseEntity.status(status).body(detail);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ProblemDetail> handleValidation(
            MethodArgumentNotValidException ex, HttpServletRequest request) {
        ProblemDetail detail =
                ProblemDetail.forStatusAndDetail(
                        HttpStatus.BAD_REQUEST,
                        "Yuborilgan ma’lumotlar noto‘g‘ri. Maydonlarni tekshirib qayta urinib ko‘ring.");
        detail.setType(URI.create("https://anti-userbot.local/problems/validation-error"));
        detail.setTitle("Noto‘g‘ri ma’lumot");
        detail.setInstance(URI.create(request.getRequestURI()));
        detail.setProperty("traceId", currentTraceId());
        detail.setProperty(
                "errors",
                ex.getBindingResult().getFieldErrors().stream()
                        .map(FieldError::getField)
                        .distinct()
                        .toList());
        return ResponseEntity.badRequest().body(detail);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ProblemDetail> handleIllegalArgument(
            IllegalArgumentException ex, HttpServletRequest request) {
        ProblemDetail detail =
                ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, safeMessage(ex));
        detail.setType(URI.create("https://anti-userbot.local/problems/bad-request"));
        detail.setTitle("Noto‘g‘ri so‘rov");
        detail.setInstance(URI.create(request.getRequestURI()));
        detail.setProperty("traceId", currentTraceId());
        return ResponseEntity.badRequest().body(detail);
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ProblemDetail> handleAccessDenied(
            AccessDeniedException ex, HttpServletRequest request) {
        ProblemDetail detail =
                ProblemDetail.forStatusAndDetail(
                        HttpStatus.FORBIDDEN,
                        "Sizda bu amalni bajarish uchun ruxsat yo‘q. Guruh boshqaruvchisiga murojaat qiling.");
        detail.setType(URI.create("https://anti-userbot.local/problems/forbidden"));
        detail.setTitle("Ruxsat yo‘q");
        detail.setInstance(URI.create(request.getRequestURI()));
        detail.setProperty("traceId", currentTraceId());
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(detail);
    }

    @ExceptionHandler({
        HttpMessageNotReadableException.class,
        MethodArgumentTypeMismatchException.class
    })
    public ResponseEntity<ProblemDetail> handleUnreadable(
            Exception ex, HttpServletRequest request) {
        ProblemDetail detail =
                ProblemDetail.forStatusAndDetail(
                        HttpStatus.BAD_REQUEST,
                        "So‘rov shakli noto‘g‘ri. Ma’lumotlarni tekshirib qayta urinib ko‘ring.");
        detail.setType(URI.create("https://anti-userbot.local/problems/bad-request"));
        detail.setTitle("Noto‘g‘ri so‘rov");
        detail.setInstance(URI.create(request.getRequestURI()));
        detail.setProperty("traceId", currentTraceId());
        return ResponseEntity.badRequest().body(detail);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ProblemDetail> handleUnexpected(
            Exception ex, HttpServletRequest request) {
        if (ex instanceof ErrorResponse errorResponse) {
            // Framework errors (405, 404 no resource, 415, missing header, ...) keep their status.
            HttpStatusCode code = errorResponse.getStatusCode();
            ProblemDetail detail = errorResponse.getBody();
            detail.setInstance(URI.create(request.getRequestURI()));
            detail.setProperty("traceId", currentTraceId());
            log.debug(
                    "Request rejected with status {}: {}",
                    code.value(),
                    ex.getClass().getSimpleName());
            return ResponseEntity.status(code).headers(errorResponse.getHeaders()).body(detail);
        }
        String traceId = currentTraceId();
        log.error("Unhandled exception traceId={}", traceId, ex);
        ProblemDetail detail =
                ProblemDetail.forStatusAndDetail(
                        HttpStatus.INTERNAL_SERVER_ERROR,
                        "Kechirasiz, so‘rovingizni bajarishda muammo yuz berdi. Birozdan keyin qayta urinib ko‘ring.");
        detail.setType(URI.create("https://anti-userbot.local/problems/internal-error"));
        detail.setTitle("Ichki xatolik");
        detail.setInstance(URI.create(request.getRequestURI()));
        detail.setProperty("traceId", traceId);
        return ResponseEntity.internalServerError().body(detail);
    }

    /**
     * Message that is safe to return to a client: no class/package names (e.g. enum valueOf
     * errors), no secrets or phone numbers, bounded length.
     */
    static String safeMessage(RuntimeException ex) {
        String message = ex.getMessage();
        if (message == null
                || message.isBlank()
                || message.contains("No enum constant")
                || INTERNAL_NAME.matcher(message).find()) {
            return "Noto‘g‘ri so‘rov";
        }
        return LogSanitizer.sanitize(message.length() > 200 ? message.substring(0, 200) : message);
    }

    private static HttpStatus resolveStatus(DomainException ex) {
        String name = ex.getClass().getSimpleName();
        if (name.contains("NotFound")) {
            return HttpStatus.NOT_FOUND;
        }
        if (name.contains("NotAuthorized") || name.contains("InvalidCallbackSignature")) {
            return HttpStatus.FORBIDDEN;
        }
        if (name.contains("Already") || name.contains("Conflict") || name.contains("Concurrency")) {
            return HttpStatus.CONFLICT;
        }
        return HttpStatus.BAD_REQUEST;
    }

    private static String currentTraceId() {
        String mdcTrace = MDC.get("traceId");
        return mdcTrace != null ? mdcTrace : UUID.randomUUID().toString();
    }
}
