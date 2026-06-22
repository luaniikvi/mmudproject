package com.payment.fraud.controller;

import com.payment.common.dto.FraudScoreRequest;
import com.payment.common.dto.FraudScoreResponse;
import com.payment.fraud.service.FraudEngineService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/fraud")
public class FraudController {

    private final FraudEngineService fraudService;

    public FraudController(FraudEngineService fraudService) {
        this.fraudService = fraudService;
    }

    @PostMapping("/score")
    public ResponseEntity<FraudScoreResponse> score(@RequestBody FraudScoreRequest request) {
        return ResponseEntity.ok(fraudService.scoreTransaction(request));
    }

    @GetMapping("/health")
    public ResponseEntity<?> health() {
        return ResponseEntity.ok().build();
    }
}
