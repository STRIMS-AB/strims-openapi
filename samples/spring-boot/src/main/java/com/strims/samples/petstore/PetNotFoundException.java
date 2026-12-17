package com.strims.samples.petstore;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** No pet has the requested id. */
@ResponseStatus(code = HttpStatus.NOT_FOUND, reason = "No such pet")
public class PetNotFoundException extends RuntimeException {

    public PetNotFoundException(long id) {
        super("No pet with id " + id);
    }
}
