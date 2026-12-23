package uz.chustpop.antiuserbot.detection.domain;

public enum SignalCode {
    A1(60),
    A2(0),
    A3(100),
    B1(20),
    B2(25),
    C1(15),
    C2(5);

    private final int baseScore;

    SignalCode(int baseScore) {
        this.baseScore = baseScore;
    }

    public int baseScore() {
        return baseScore;
    }
}
