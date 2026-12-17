package dev.strims.samples.petstore;

/** A pet with the same name and category already exists. */
public class DuplicatePetException extends RuntimeException {

    public DuplicatePetException(String name) {
        super("There is already a pet called " + name);
    }
}
