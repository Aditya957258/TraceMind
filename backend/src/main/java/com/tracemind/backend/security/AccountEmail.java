package com.tracemind.backend.security;

import java.util.Locale;
import java.util.regex.Pattern;

final class AccountEmail {

    private static final Pattern FORMAT = Pattern.compile(
            "^[A-Za-z0-9.!#$%&'*+/=?^_`{|}~-]+"
            + "@[A-Za-z0-9-]+"
            + "(\\.[A-Za-z0-9-]+)+$");

    private AccountEmail() {
    }

    static String normalize(String input) {

        if (input == null) {
            throw new IllegalArgumentException(
                    "Email is required");
        }

        String email = input.strip()
                .toLowerCase(Locale.ROOT);

        if (email.length() > 254
                || !FORMAT.matcher(email).matches()) {

            throw new IllegalArgumentException(
                    "Invalid email address");
        }

        int separator = email.indexOf('@');

        String local = email.substring(0, separator);
        String domain = email.substring(separator + 1);

        if (local.length() > 64
                || local.startsWith(".")
                || local.endsWith(".")
                || local.contains("..")) {

            throw new IllegalArgumentException(
                    "Invalid email address");
        }

        for (String label : domain.split("\\.")) {

            if (label.length() > 63
                    || label.startsWith("-")
                    || label.endsWith("-")) {

                throw new IllegalArgumentException(
                        "Invalid email address");
            }
        }

        return email;
    }
}
