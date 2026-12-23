package uz.chustpop.antiuserbot.classification.application.port.out;

public interface PhoneCryptoPort {

    byte[] encrypt(String e164Phone);

    byte[] hmac(String e164Phone);
}
