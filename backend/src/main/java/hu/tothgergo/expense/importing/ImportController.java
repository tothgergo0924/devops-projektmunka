package hu.tothgergo.expense.importing;

import hu.tothgergo.expense.NotFoundException;
import hu.tothgergo.expense.user.Users;
import java.io.IOException;
import java.io.InputStream;
import java.security.Principal;
import java.util.List;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/imports")
class ImportController {

    record ErrorLine(int line, String code) {}

    private final ImportUploader uploader;
    private final ImportJobRepository jobs;
    private final ImportErrorRepository errors;
    private final Users users;

    ImportController(ImportUploader uploader, ImportJobRepository jobs, ImportErrorRepository errors, Users users) {
        this.uploader = uploader;
        this.jobs = jobs;
        this.errors = errors;
        this.users = users;
    }

    /** 202: queued; 422: rejected file (empty, not UTF-8, bad header) – see the error handler. */
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    ResponseEntity<ImportJobView> upload(@RequestParam("file") MultipartFile file, Principal principal) throws IOException {
        long userId = users.idOf(principal);
        String name = file.getOriginalFilename() == null || file.getOriginalFilename().isBlank() ? "upload.csv" : file.getOriginalFilename();
        try (InputStream in = file.getInputStream()) {
            long jobId = uploader.upload(userId, name.length() > 255 ? name.substring(0, 255) : name, in);
            return ResponseEntity.accepted().body(find(userId, jobId));
        }
    }

    @GetMapping
    List<ImportJobView> list(Principal principal) {
        return jobs.findTop50ByUserIdOrderByIdDesc(users.idOf(principal)).stream().map(ImportJobView::of).toList();
    }

    @GetMapping("/{id}")
    ImportJobView get(@PathVariable long id, Principal principal) {
        return find(users.idOf(principal), id);
    }

    @GetMapping("/{id}/errors")
    List<ErrorLine> errors(@PathVariable long id, Principal principal) {
        find(users.idOf(principal), id); // 404 if it is someone else's job
        return errors.findByJobIdOrderByLineNo(id).stream().map(e -> new ErrorLine(e.getLineNo(), e.getCode())).toList();
    }

    private ImportJobView find(long userId, long jobId) {
        return jobs.findByIdAndUserId(jobId, userId)
                .map(ImportJobView::of)
                .orElseThrow(() -> new NotFoundException("import job " + jobId));
    }
}
