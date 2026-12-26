package uz.chustpop.antiuserbot.externalsource.domain;

public class WatchedGroupIsNotASourceException extends IllegalArgumentException {

    public WatchedGroupIsNotASourceException() {
        super("Bu asosiy guruh, u tashqi manba bo'la olmaydi");
    }
}
