package com.tomatolive.eval.api;

import com.tomatolive.eval.api.EvalDtos.EvalActorsRequest;
import com.tomatolive.eval.api.EvalDtos.EvalActorsResponse;
import com.tomatolive.eval.service.EvalService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/eval")
@Tag(name = "Evaluation", description = "Automated evaluation actor provisioning hook (disabled unless EVAL_ENDPOINTS_ENABLED=true and X-Eval-Key matches)")
public class EvalController {

    public static final String EVAL_KEY_HEADER = "X-Eval-Key";

    private final EvalService evalService;

    public EvalController(EvalService evalService) {
        this.evalService = evalService;
    }

    @PostMapping("/actors")
    @Operation(
            summary = "Batch-provision evaluation riders, restaurants, and customers near a coordinate",
            description = "Enabled only when EVAL_ENDPOINTS_ENABLED=true and protected by the X-Eval-Key header matching EVAL_API_KEY.",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(
                    required = true,
                    content = @Content(
                            examples = @ExampleObject(
                                    name = "Standard eval batch",
                                    value = """
                                            {
                                              "riders": 2,
                                              "restaurants": 2,
                                              "customers": 2,
                                              "near": {
                                                "lat": 12.9716,
                                                "lng": 77.5946
                                              },
                                              "rider_capacity": 2
                                            }
                                            """
                            )
                    )
            )
    )
    @ApiResponses({
            @ApiResponse(
                    responseCode = "201",
                    description = "Actors provisioned",
                    content = @Content(
                            examples = @ExampleObject(
                                    value = """
                                            {
                                              "riders": [{"id": "1", "token": "<jwt>", "capacity": 2}],
                                              "restaurants": [{"id": "1", "token": "<jwt>"}],
                                              "customers": [{"id": "1", "token": "<jwt>"}]
                                            }
                                            """
                            )
                    )
            ),
            @ApiResponse(responseCode = "400", description = "Invalid request body"),
            @ApiResponse(responseCode = "401", description = "Missing, unconfigured, or invalid X-Eval-Key"),
            @ApiResponse(responseCode = "403", description = "Evaluation endpoints are disabled")
    })
    public ResponseEntity<EvalActorsResponse> createActors(
            @Parameter(description = "Evaluation API key matching EVAL_API_KEY", required = true)
            @RequestHeader(value = EVAL_KEY_HEADER, required = false) String evalKeyHeader,
            @Valid @RequestBody EvalActorsRequest request
    ) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(evalService.provisionActors(request, evalKeyHeader));
    }
}
