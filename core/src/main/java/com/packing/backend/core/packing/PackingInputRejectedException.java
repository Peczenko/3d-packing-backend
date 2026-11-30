package com.packing.backend.core.packing;

import com.packing.backend.domain.shared.DomainRuleViolationException;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

public class PackingInputRejectedException extends DomainRuleViolationException {

    private final Map<String, String> errors;

    public PackingInputRejectedException(Map<String, String> errors) {
        this("One or more items cannot be packed", errors);
    }

    public PackingInputRejectedException(String message, Map<String, String> errors) {
        super(message);
        this.errors = Collections.unmodifiableMap(new LinkedHashMap<>(errors));
    }

    public Map<String, String> errors() {
        return errors;
    }
}
