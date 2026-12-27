package com.circleup.admin_service.controller;

import com.circleup.admin_service.config.OpenApiConfig;
import com.circleup.admin_service.dto.CreateReportRequest;
import com.circleup.admin_service.dto.ReportCreatedResponse;
import com.circleup.admin_service.exception.ApiErrorResponse;
import com.circleup.admin_service.service.ReportIntakeService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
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
@Tag(name = "Report Submission", description = "Authenticated user endpoint for submitting moderation reports")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH_SCHEME)
public class ReportSubmissionController {

    private final ReportIntakeService reportIntakeService;

    public ReportSubmissionController(ReportIntakeService reportIntakeService) {
        this.reportIntakeService = reportIntakeService;
    }

    @PostMapping
    @Operation(
            summary = "Submit a moderation report",
            description = "Creates a new moderation report in PENDING status. Reporter identity is resolved strictly from the verified JWT."
    )
    @ApiResponses({
            @ApiResponse(
                    responseCode = "201",
                    description = "Report created successfully",
                    content = @Content(schema = @Schema(implementation = ReportCreatedResponse.class))
            ),
            @ApiResponse(
                    responseCode = "400",
                    description = "Invalid or missing request fields",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))
            ),
            @ApiResponse(
                    responseCode = "401",
                    description = "Missing or invalid Bearer JWT",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))
            ),
            @ApiResponse(
                    responseCode = "409",
                    description = "Active report already exists for this reporter and target",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))
            )
    })
    public ResponseEntity<ReportCreatedResponse> submitReport(@Valid @RequestBody CreateReportRequest request) {
        ReportCreatedResponse created = reportIntakeService.submitReport(request);
        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}")
                .buildAndExpand(created.id())
                .toUri();
        return ResponseEntity.created(location).body(created);
    }
}
