package uz.chustpop.antiuserbot.shared.domain;

public class OptimisticConcurrencyException extends DomainException {

    public OptimisticConcurrencyException(String message) {
        super(message);
    }
}
