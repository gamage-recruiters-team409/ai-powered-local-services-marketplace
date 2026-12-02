package com.gamagerecruiters.marketplace.modules.completion.photo;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.gamagerecruiters.marketplace.common.util.ApiPaths;
import com.gamagerecruiters.marketplace.modules.auth.security.CurrentUser;

/** S02 – the provider uploads a completion photo (multipart field {@code file}). */
@RestController
@RequestMapping(ApiPaths.API_V1 + "/bookings/{bookingId}/completion/photos")
public class CompletionPhotoController {

    private final CompletionPhotoService photoService;

    public CompletionPhotoController(CompletionPhotoService photoService) {
        this.photoService = photoService;
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasRole('PROVIDER')")
    public ResponseEntity<CompletionPhotoResponse> upload(@PathVariable String bookingId,
                                                          @RequestParam("file") MultipartFile file) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(photoService.upload(bookingId, CurrentUser.getUserId(), file));
    }
}
