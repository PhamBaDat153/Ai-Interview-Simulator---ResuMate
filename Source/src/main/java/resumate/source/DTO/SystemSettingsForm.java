package resumate.source.DTO;

/**
 * Cài đặt chung của trang web trên trang quản trị.
 */
public record SystemSettingsForm(Integer aiAccountLimit, Integer aiGuestLimit,
                                 Boolean voiceEnabled, Boolean coachingEnabled, String siteNotice) {

    // Trình duyệt không gửi ô chưa tích.
    public SystemSettingsForm {
        voiceEnabled = Boolean.TRUE.equals(voiceEnabled);
        coachingEnabled = Boolean.TRUE.equals(coachingEnabled);
    }
}
