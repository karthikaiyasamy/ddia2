package com.ddia2.alertfeed;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Entry point for the DDIA2 Clinical Alert Feed backend.
 *
 * <p>Uses plain Spring {@code JdbcTemplate} instead of JPA/Hibernate on purpose so every SQL
 * query, index lookup, join, and transaction boundary stays visible when reading
 * {@code EXPLAIN ANALYZE} plans and JFR profiles.
 *
 * <p>See {@code notes/ch02.md} for the fan-out experiments and {@code notes/README.md} for the
 * chapter-by-chapter roadmap.
 */
@SpringBootApplication
public class AlertFeedApplication {
    public static void main(String[] args) {
        SpringApplication.run(AlertFeedApplication.class, args);
    }
}
