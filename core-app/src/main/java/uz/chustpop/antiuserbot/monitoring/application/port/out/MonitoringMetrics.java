package uz.chustpop.antiuserbot.monitoring.application.port.out;

public interface MonitoringMetrics {

    void recordUpdateReceived(String updateType);
}
