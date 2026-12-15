package com.faction.clientportal.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Response;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.S3Object;

import java.util.List;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class StorageServiceListTest {

    private S3Client s3;
    private StorageService storage;

    @BeforeEach
    void setUp() {
        s3 = mock(S3Client.class);
        storage = new StorageService(s3);
        ReflectionTestUtils.setField(storage, "bucket", "b");
    }

    private static S3Object obj(String k) { return S3Object.builder().key(k).build(); }

    @Test
    void listKeysReturnsAllPagesUnderPrefix() {
        when(s3.listObjectsV2(any(ListObjectsV2Request.class)))
                .thenReturn(ListObjectsV2Response.builder().contents(obj("reports/a/1"), obj("reports/a/2"))
                        .isTruncated(true).nextContinuationToken("t1").build())
                .thenReturn(ListObjectsV2Response.builder().contents(obj("reports/a/3"))
                        .isTruncated(false).build());

        assertEquals(List.of("reports/a/1", "reports/a/2", "reports/a/3"), storage.listKeys("reports/a/"));

        ArgumentCaptor<ListObjectsV2Request> cap = ArgumentCaptor.forClass(ListObjectsV2Request.class);
        verify(s3, times(2)).listObjectsV2(cap.capture());
        assertEquals("reports/a/", cap.getAllValues().get(0).prefix());
        assertNull(cap.getAllValues().get(0).continuationToken());
        assertEquals("t1", cap.getAllValues().get(1).continuationToken());
    }

    @Test
    void listKeysEmptyPrefixMatchReturnsEmpty() {
        when(s3.listObjectsV2(any(ListObjectsV2Request.class)))
                .thenReturn(ListObjectsV2Response.builder().isTruncated(false).build());
        assertTrue(storage.listKeys("nothing/").isEmpty());
    }

    @Test
    @SuppressWarnings("unchecked")
    void deleteMissingKeyDoesNotThrow() {
        when(s3.deleteObject(any(Consumer.class))).thenThrow(NoSuchKeyException.builder().build());
        assertDoesNotThrow(() -> storage.deleteObject("gone"));
    }
}
