package com.strims.samples.library;

import java.util.List;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.DefaultValue;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;

/** The books of the library. */
@Path("books")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
public class BookResource {

    /**
     * Searches the catalog.
     *
     * @param query words in the title or the author's name
     * @param limit at most this many books
     * @return the matching books
     */
    @GET
    public List<Book> search(@QueryParam("q") String query, @QueryParam("limit") @DefaultValue("20") int limit) {
        return List.of();
    }

    /**
     * Gets a book by ISBN.
     *
     * @param isbn the book's ISBN-13
     * @return the book
     * @throws NotFoundException if the library doesn't have this book
     */
    @GET
    @Path("{isbn: \\d{13}}")
    public Book get(@PathParam("isbn") String isbn) {
        throw new NotFoundException();
    }

    /**
     * Adds a book to the catalog.
     *
     * @param book the book to add
     * @return the stored book
     */
    @POST
    public Book add(Book book) {
        return book;
    }

    /**
     * Removes a book from the catalog.
     *
     * @param isbn the book's ISBN-13
     */
    @DELETE
    @Path("{isbn}")
    public void remove(@PathParam("isbn") String isbn) {
    }

    /**
     * The reviews of a book.
     *
     * @param isbn the book's ISBN-13
     */
    @Path("{isbn}/reviews")
    public ReviewResource reviews(@PathParam("isbn") String isbn) {
        return new ReviewResource(isbn);
    }
}
