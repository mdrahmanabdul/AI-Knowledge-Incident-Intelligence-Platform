/**
 * Use cases (the "inside" of the hexagon).
 *
 * <ul>
 *   <li>{@code port.in}  - what the outside world can ask us to do (driven by controllers).</li>
 *   <li>{@code port.out} - what we need from the outside world (object storage...).
 *       Adapters in {@code adapter.out} implement these.</li>
 * </ul>
 *
 * Pragmatic choice for now: services use the Spring Data repositories directly
 * (they are already interfaces) and Spring's transaction support. Object storage
 * gets a real port because the S3 SDK is a heavy dependency we want to keep at the edge.
 */
package com.akiip.ingestion.application;
