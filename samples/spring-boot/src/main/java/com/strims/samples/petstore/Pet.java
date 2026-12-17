package com.strims.samples.petstore;

import java.time.LocalDate;
import java.util.List;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/**
 * A pet in the store.
 *
 * @param id the pet's id, assigned by the store
 * @param name what the pet answers to
 * @param category the kind of animal
 * @param tags free-form labels, such as {@code "friendly"}
 * @param birthDate when the pet was born, if known
 */
@NullMarked
public record Pet(long id, @NotBlank @Size(max = 50) String name, Category category, List<String> tags,
                  @Nullable LocalDate birthDate) {
}
