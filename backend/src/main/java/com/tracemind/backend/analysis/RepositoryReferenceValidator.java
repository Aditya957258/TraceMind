package com.tracemind.backend.analysis;

import java.util.regex.Pattern;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

final class RepositoryReferenceValidator {

    private static final Pattern SAFE_REF =
            Pattern.compile("[A-Za-z0-9_./-]{1,200}");

    private RepositoryReferenceValidator() {
    }

    static void validate(String ref, String message) {
        if (ref == null) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, message);
        }

        boolean invalid = !SAFE_REF.matcher(ref).matches()
                || ref.startsWith("/")
                || ref.endsWith("/")
                || ref.contains("..")
                || ref.contains("//");

        if (!invalid) {
            for (String component : ref.split("/")) {
                if (component.startsWith(".")
                        || component.endsWith(".")
                        || component.endsWith(".lock")) {
                    invalid = true;
                    break;
                }
            }
        }

        if (invalid) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    message
            );
        }
    }
}
