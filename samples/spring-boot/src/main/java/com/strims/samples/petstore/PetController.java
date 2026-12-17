package com.strims.samples.petstore;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import jakarta.validation.Valid;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Everything about the pets in the store. */
@RestController
@RequestMapping("/pets")
public class PetController {

    private final Map<Long, Pet> pets = new ConcurrentHashMap<>();
    private final AtomicLong ids = new AtomicLong();

    /**
     * Lists the pets in the store.
     *
     * <p>Pets are sorted by id.
     *
     * @param category only pets of this kind
     * @param limit at most this many pets
     * @return the pets, oldest first
     */
    @GetMapping
    public List<Pet> list(@RequestParam(required = false) @Nullable Category category,
                          @RequestParam(defaultValue = "20") int limit) {
        List<Pet> result = new ArrayList<>();
        pets.values().stream()
                .filter(pet -> category == null || pet.category() == category)
                .sorted((a, b) -> Long.compare(a.id(), b.id()))
                .limit(limit)
                .forEach(result::add);
        return result;
    }

    /**
     * Finds a pet by id.
     *
     * @param id the pet's id
     * @return the pet
     * @throws PetNotFoundException if no pet has this id
     */
    @GetMapping("/{id}")
    public Pet get(@PathVariable long id) {
        Pet pet = pets.get(id);
        if (pet == null) {
            throw new PetNotFoundException(id);
        }
        return pet;
    }

    /**
     * Adds a pet to the store.
     *
     * @param pet the pet to add
     * @return the stored pet, with its id
     * @throws DuplicatePetException if a pet with this name and category exists
     */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Pet create(@Valid @RequestBody NewPet pet) {
        boolean exists = pets.values().stream()
                .anyMatch(other -> other.name().equals(pet.name()) && other.category() == pet.category());
        if (exists) {
            throw new DuplicatePetException(pet.name());
        }
        long id = ids.incrementAndGet();
        Pet stored = new Pet(id, pet.name(), pet.category(), pet.tags() == null ? List.of() : pet.tags(), pet.birthDate());
        pets.put(id, stored);
        return stored;
    }

    /**
     * Removes a pet from the store.
     *
     * @param id the pet's id
     * @throws PetNotFoundException if no pet has this id
     */
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable long id) {
        if (pets.remove(id) == null) {
            throw new PetNotFoundException(id);
        }
    }
}
