package chat.anonymous.app.dto;

import lombok.Data;
import lombok.AllArgsConstructor;
import lombok.NoArgsConstructor;

@Data
@AllArgsConstructor
@NoArgsConstructor
public class SessionInitResponse {
    private String sessionToken;
    private String fingerprintHash;
}
