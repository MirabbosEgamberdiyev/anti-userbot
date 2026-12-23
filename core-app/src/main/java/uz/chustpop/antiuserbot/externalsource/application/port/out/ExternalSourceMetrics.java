package uz.chustpop.antiuserbot.externalsource.application.port.out;

public interface ExternalSourceMetrics {

    void recordLeakMatch();

    void setWorkerUp(boolean up);
}
