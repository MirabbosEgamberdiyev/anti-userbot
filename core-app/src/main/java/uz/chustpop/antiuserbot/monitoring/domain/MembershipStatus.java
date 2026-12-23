package uz.chustpop.antiuserbot.monitoring.domain;

public enum MembershipStatus {
    MEMBER,
    ADMIN,
    CREATOR,
    LEFT,
    KICKED,
    RESTRICTED,
    UNKNOWN;

    public boolean isActiveInGroup() {
        return this == MEMBER || this == ADMIN || this == CREATOR || this == RESTRICTED;
    }

    public boolean isGroupAdmin() {
        return this == ADMIN || this == CREATOR;
    }

    public static MembershipStatus fromTelegramStatus(String status) {
        if (status == null) {
            return UNKNOWN;
        }
        return switch (status.toLowerCase()) {
            case "member" -> MEMBER;
            case "administrator" -> ADMIN;
            case "creator" -> CREATOR;
            case "left" -> LEFT;
            case "kicked" -> KICKED;
            case "restricted" -> RESTRICTED;
            default -> UNKNOWN;
        };
    }
}
