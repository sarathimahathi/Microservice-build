package com.circleup.media_service.config;

import io.minio.BucketExistsArgs;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import io.minio.errors.MinioException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MinioBucketInitializerTest {

    @Mock
    private MinioClient minioClient;

    private MinioProperties minioProperties;
    private MinioBucketInitializer initializer;

    @BeforeEach
    void setUp() {
        minioProperties = new MinioProperties();
        minioProperties.setEndpoint("http://localhost:9000");
        minioProperties.setAccessKey("test-access-key");
        minioProperties.setSecretKey("test-secret-key");
        minioProperties.setBucket("circleup-media");
        initializer = new MinioBucketInitializer(minioClient, minioProperties);
    }

    @Test
    void createsBucketWhenMissing() throws Exception {
        when(minioClient.bucketExists(any(BucketExistsArgs.class))).thenReturn(false);

        initializer.ensureBucketExists();

        ArgumentCaptor<MakeBucketArgs> makeCaptor = ArgumentCaptor.forClass(MakeBucketArgs.class);
        verify(minioClient).makeBucket(makeCaptor.capture());
        assertThat(makeCaptor.getValue().bucket()).isEqualTo("circleup-media");
    }

    @Test
    void doesNotRecreateBucketWhenAlreadyPresent() throws Exception {
        when(minioClient.bucketExists(any(BucketExistsArgs.class))).thenReturn(true);

        initializer.ensureBucketExists();

        verify(minioClient, never()).makeBucket(any(MakeBucketArgs.class));
    }

    @Test
    void throwsClearExceptionWhenMinioFails() throws Exception {
        when(minioClient.bucketExists(any(BucketExistsArgs.class)))
                .thenThrow(new MinioException("connection refused"));

        assertThatThrownBy(() -> initializer.ensureBucketExists())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("circleup-media");
    }
}
