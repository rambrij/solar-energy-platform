package com.saumya.pos.shared;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

public final class DomainProblem extends ResponseStatusException {
    private final String code;
    public DomainProblem(String code, String detail) {
        this(HttpStatus.CONFLICT, code, detail);
    }
    public DomainProblem(HttpStatus status, String code, String detail) {
        super(status, detail);
        this.code = code;
    }
    public String code() { return code; }
}
