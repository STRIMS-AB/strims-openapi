package dev.strims.samples.library;

/**
 * A book.
 *
 * @param isbn the book's ISBN-13
 * @param title the title, as printed on the cover
 * @param author who wrote it
 * @param year the year it was published
 */
public record Book(String isbn, String title, String author, int year) {
}
