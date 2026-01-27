package chat.anonymous.app.controller;

import org.springframework.web.bind.annotation.*;

import java.util.HashSet;
import java.util.Set;

@RestController
@RequestMapping("/api")
@CrossOrigin(origins = "*")
public class FingerprintController {

    private final Set<String> activeFingerprints = new HashSet<>();

    @PostMapping("/register")
    public String registerDevice(@RequestBody FingerprintRequest request) {

        String hash = request.getDeviceHash();

        if (activeFingerprints.contains(hash)) {
            return "BLOCKED: Device already in session";
        }

        activeFingerprints.add(hash);
        return "ALLOWED";
    }

    @PostMapping("/leave")
    public void leave(@RequestBody FingerprintRequest request) {
        activeFingerprints.remove(request.getDeviceHash());
    }
}
