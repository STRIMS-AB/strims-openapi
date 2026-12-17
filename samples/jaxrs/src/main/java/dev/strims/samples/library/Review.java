package dev.strims.samples.library;

/**
 * What a reader thought of a book.
 *
 * @param stars from 1 to 5
 * @param text the review itself
 */
public record Review(int stars, String text) {
}
