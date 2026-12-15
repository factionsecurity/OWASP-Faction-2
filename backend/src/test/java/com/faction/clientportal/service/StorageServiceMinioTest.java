package com.faction.clientportal.service;

import com.faction.clientportal.config.TestContainersConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/** Exercises StorageService against a real MinIO container. */
@SpringBootTest
@ActiveProfiles("test")
class StorageServiceMinioTest extends TestContainersConfig {

    @Autowired private StorageService storage;

    private static void put(StorageService s, String key) {
        s.uploadBytes(key, new byte[] {1}, "application/octet-stream");
    }

    @Test
    void deleteOfNeverWrittenKeyDoesNotThrow() {
        assertThatCode(() -> storage.deleteObject("never-written/" + UUID.randomUUID()))
                .doesNotThrowAnyException();
    }

    @Test
    void listKeysReturnsExactlyTheKeysUnderThePrefix() {
        String base = "listtest-" + UUID.randomUUID();
        put(storage, base + "/a/1");
        put(storage, base + "/a/2");
        put(storage, base + "/ab/1");   // sibling sharing the textual prefix
        put(storage, base + "/b/1");

        assertThat(storage.listKeys(base + "/a/"))
                .containsExactlyInAnyOrder(base + "/a/1", base + "/a/2");
        assertThat(storage.listKeys(base + "/nothing/")).isEmpty();
    }

    @Test
    void listKeysFollowsPaginationPastOneThousandObjects() {
        String base = "pagetest-" + UUID.randomUUID() + "/";
        IntStream.range(0, 1105).parallel().forEach(i -> put(storage, base + i));

        List<String> keys = storage.listKeys(base);
        assertThat(keys).hasSize(1105).doesNotHaveDuplicates();
    }
}
