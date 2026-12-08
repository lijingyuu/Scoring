package com.scoring.backend.infra.file;

import org.springframework.web.multipart.MultipartFile;

public interface FileService {

    String uploadAvatar(MultipartFile file);
}
