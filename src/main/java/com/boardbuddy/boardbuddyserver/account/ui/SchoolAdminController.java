package com.boardbuddy.boardbuddyserver.account.ui;

import com.boardbuddy.boardbuddyserver.account.application.SchoolImportService;
import com.boardbuddy.boardbuddyserver.common.model.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/admin/schools")
@RequiredArgsConstructor
public class SchoolAdminController {

    private final SchoolImportService schoolImportService;

    @PostMapping("/import")
    public ResponseEntity<ApiResponse<SchoolImportService.ImportResult>> importSchools(
            @CurrentAccount Long accountId,
            @RequestParam(defaultValue = "true") boolean dryRun,
            @Valid @RequestBody ImportRequest request
    ) {
        SchoolImportService.ImportResult result = schoolImportService.importSchools(
                accountId,
                request.schools(),
                dryRun
        );
        int status = dryRun ? 200 : 201;
        return ResponseEntity.status(dryRun ? HttpStatus.OK : HttpStatus.CREATED)
                .body(ApiResponse.success(status, dryRun ? "School import preview" : "Schools imported", result));
    }

    public record ImportRequest(
            @Valid @NotEmpty @Size(max = 500) List<SchoolImportService.SchoolInput> schools
    ) { }
}
