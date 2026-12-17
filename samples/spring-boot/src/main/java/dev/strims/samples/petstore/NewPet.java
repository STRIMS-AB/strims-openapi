package dev.strims.samples.petstore;

import java.time.LocalDate;
import java.util.List;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/**
 * A pet to add to the store.
 *
 * @param name what the pet answers to
 * @param category the kind of animal
 * @param tags free-form labels
 * @param birthDate when the pet was born, if known
 */
@NullMarked
public record NewPet(@NotBlank @Size(max = 50) String name, Category category, @Nullable List<String> tags,
                     @Nullable LocalDate birthDate) {
}
