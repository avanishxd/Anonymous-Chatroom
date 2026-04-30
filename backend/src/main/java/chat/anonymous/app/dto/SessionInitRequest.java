package chat.anonymous.app.dto;

import lombok.Data;

@Data
public class SessionInitRequest {
    private String fingerprintHash;
}
