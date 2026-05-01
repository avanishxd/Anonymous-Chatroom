package chat.anonymous.app.dto;

import lombok.Data;

@Data
public class MatchRequest {
    private String fingerprint;
    private String interest;
    private String recaptchaToken;
    private String captchaStatus;
    private String displayName;
}
