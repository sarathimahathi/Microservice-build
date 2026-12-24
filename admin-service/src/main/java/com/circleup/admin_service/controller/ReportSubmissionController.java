package com.circleup.admin_service.controller;

import com.circleup.admin_service.dto.CreateReportRequest;
import com.circleup.admin_service.dto.ReportCreatedResponse;
import com.circleup.admin_service.service.ReportIntakeService;
import jakarta.validation.Valid;
import java.net.URI;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

@RestController
@RequestMapping("/api/v1/reports")
public class ReportSubmissionController {

    private final ReportIntakeService reportIntakeService;

    public ReportSubmissionController(ReportIntakeService reportIntakeService) {
        this.reportIntakeService = reportIntakeService;
    }

    @PostMapping
    public ResponseEntity<ReportCreatedResponse> submitReport(@Valid @RequestBody CreateReportRequest request) {
        ReportCreatedResponse created = reportIntakeService.submitReport(request);
        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}")
                .buildAndExpand(created.id())
                .toUri();
        return ResponseEntity.created(location).body(created);
    }
}
