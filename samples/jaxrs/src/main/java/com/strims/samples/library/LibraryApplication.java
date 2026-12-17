package com.strims.samples.library;

import jakarta.ws.rs.ApplicationPath;
import jakarta.ws.rs.core.Application;

/**
 * A small library, to show what strims-openapi generates for Jakarta REST.
 *
 * <p>The application path prefixes every resource path.
 */
@ApplicationPath("/api")
public class LibraryApplication extends Application {
}
