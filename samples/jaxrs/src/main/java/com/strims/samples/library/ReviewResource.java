package com.strims.samples.library;

import java.util.List;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;

/** The reviews of one book; reached through {@link BookResource#reviews(String)}. */
@Produces(MediaType.APPLICATION_JSON)
public class ReviewResource {

    private final String isbn;

    public ReviewResource(String isbn) {
        this.isbn = isbn;
    }

    /**
     * Lists the reviews of the book.
     *
     * @return the reviews, newest first
     */
    @GET
    public List<Review> list() {
        return List.of();
    }

    /**
     * Reviews the book.
     *
     * @param review the review
     */
    @POST
    public void add(Review review) {
    }
}
