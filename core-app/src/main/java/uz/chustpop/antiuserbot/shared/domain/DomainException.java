package uz.chustpop.antiuserbot.shared.domain;

/** Base exception for all domain rule violations. */
public abstract class DomainException extends RuntimeException {

    protected DomainException(String message) {
        super(message);
    }

    protected DomainException(String message, Throwable cause) {
        super(message, cause);
    }
}
