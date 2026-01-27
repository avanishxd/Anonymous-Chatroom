package chat.anonymous.app.controller;

import chat.anonymous.app.dto.MatchRequest;
import chat.anonymous.app.dto.MatchResponse;
import chat.anonymous.app.service.MatchService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.context.request.async.DeferredResult;

@RestController
@RequestMapping("/api")
@CrossOrigin(origins = "*")
public class MatchController {

    @Autowired
    private MatchService matchService;

    @PostMapping("/match")
    public DeferredResult<MatchResponse> match(@RequestBody MatchRequest request) {
        // Set timeout to 30 seconds
        DeferredResult<MatchResponse> deferredResult = new DeferredResult<>(30000L);
        matchService.findMatch(request, deferredResult);
        return deferredResult;
    }
}
