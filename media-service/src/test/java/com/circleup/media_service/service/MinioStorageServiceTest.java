package com.circleup.media_service.service;

import com.circleup.media_service.config.MinioConfig;
import com.circleup.media_service.config.MinioProperties;
import com.circleup.media_service.exception.StorageException;
import com.circleup.media_service.exception.UploadedObjectNotFoundException;
import io.minio.Checksum;
import io.minio.GetObjectArgs;
import io.minio.GetObjectResponse;
import io.minio.GetPresignedObjectUrlArgs;
import io.minio.Http;
import io.minio.MinioClient;
import io.minio.ObjectWriteResponse;
import io.minio.PostPolicy;
import io.minio.PutObjectArgs;
import io.minio.RemoveObjectArgs;
import io.minio.StatObjectArgs;
import io.minio.StatObjectResponse;
import io.minio.errors.ErrorResponseException;
import io.minio.errors.MinioException;
import io.minio.messages.ErrorResponse;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import okhttp3.Headers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MinioStorageServiceTest {

    @Mock
    private MinioClient minioClient;

    private MinioProperties minioProperties;
    private MinioStorageService storageService;

    @BeforeEach
    void setUp() {
        minioProperties = new MinioProperties();
        minioProperties.setEndpoint("http://localhost:9000");
        minioProperties.setAccessKey("test-access");
        minioProperties.setSecretKey("test-secret");
        minioProperties.setBucket("circleup-media");
        minioProperties.setPresignedUrlExpirySeconds(300);
        storageService = new MinioStorageService(minioClient, minioProperties);
    }

    @Test
    void generatesOpaqueObjectKeyWithoutOriginalFilename() {
        String key = storageService.generateOpaqueObjectKey("groups/group-1/originals");

        assertThat(key).startsWith("groups/group-1/originals/");
        assertThat(key.length()).isGreaterThan("groups/group-1/originals/".length());
    }

    @Test
    void uploadsObjectWithBucketKeyAndContentType() throws Exception {
        byte[] content = "image-bytes".getBytes(StandardCharsets.UTF_8);
        when(minioClient.putObject(any(PutObjectArgs.class))).thenReturn(mock(ObjectWriteResponse.class));

        storageService.uploadObject(
                "groups/g1/originals/550e8400-e29b-41d4-a716-446655440000",
                new ByteArrayInputStream(content),
                content.length,
                "image/jpeg");

        ArgumentCaptor<PutObjectArgs> captor = ArgumentCaptor.forClass(PutObjectArgs.class);
        verify(minioClient).putObject(captor.capture());
        PutObjectArgs args = captor.getValue();
        assertThat(args.bucket()).isEqualTo("circleup-media");
        assertThat(args.object()).isEqualTo("groups/g1/originals/550e8400-e29b-41d4-a716-446655440000");
        assertThat(args.contentType().toString()).isEqualTo("image/jpeg");
        assertThat(args.objectSize()).isEqualTo(content.length);
    }

    @Test
    void wrapsUploadMinioExceptionAsStorageException() throws Exception {
        when(minioClient.putObject(any(PutObjectArgs.class)))
                .thenThrow(new MinioException("upload failed"));

        assertThatThrownBy(() -> storageService.uploadObject(
                "groups/g1/originals/abc",
                new ByteArrayInputStream(new byte[]{1, 2, 3}),
                3L,
                "image/png"))
                .isInstanceOf(StorageException.class)
                .hasMessageContaining("groups/g1/originals/abc");
    }

    @Test
    void downloadsObjectStreamFromConfiguredBucket() throws Exception {
        byte[] expected = "hello-media".getBytes(StandardCharsets.UTF_8);
        GetObjectResponse response = new GetObjectResponse(
                Headers.of(),
                "circleup-media",
                "",
                "groups/g1/originals/abc",
                new ByteArrayInputStream(expected));
        when(minioClient.getObject(any(GetObjectArgs.class))).thenReturn(response);

        try (InputStream result = storageService.downloadObject("groups/g1/originals/abc")) {
            assertThat(result.readAllBytes()).isEqualTo(expected);
        }

        ArgumentCaptor<GetObjectArgs> captor = ArgumentCaptor.forClass(GetObjectArgs.class);
        verify(minioClient).getObject(captor.capture());
        assertThat(captor.getValue().bucket()).isEqualTo("circleup-media");
        assertThat(captor.getValue().object()).isEqualTo("groups/g1/originals/abc");
    }

    @Test
    void wrapsDownloadFailureAsStorageException() throws Exception {
        when(minioClient.getObject(any(GetObjectArgs.class)))
                .thenThrow(new MinioException("download failed"));

        assertThatThrownBy(() -> storageService.downloadObject("groups/g1/originals/abc"))
                .isInstanceOf(StorageException.class)
                .hasMessageContaining("groups/g1/originals/abc");
    }

    @Test
    void deletesObjectFromConfiguredBucket() throws Exception {
        storageService.deleteObject("groups/g1/originals/abc");

        ArgumentCaptor<RemoveObjectArgs> captor = ArgumentCaptor.forClass(RemoveObjectArgs.class);
        verify(minioClient).removeObject(captor.capture());
        assertThat(captor.getValue().bucket()).isEqualTo("circleup-media");
        assertThat(captor.getValue().object()).isEqualTo("groups/g1/originals/abc");
    }

    @Test
    void wrapsDeleteFailureAsStorageException() throws Exception {
        doThrow(new MinioException("delete failed"))
                .when(minioClient).removeObject(any(RemoveObjectArgs.class));

        assertThatThrownBy(() -> storageService.deleteObject("groups/g1/originals/abc"))
                .isInstanceOf(StorageException.class)
                .hasMessageContaining("groups/g1/originals/abc");
    }

    @Test
    void returnsTrueWhenObjectExists() throws Exception {
        when(minioClient.statObject(any(StatObjectArgs.class))).thenReturn(mock(StatObjectResponse.class));

        boolean exists = storageService.objectExists("groups/g1/originals/abc");

        assertThat(exists).isTrue();
    }

    @Test
    void returnsFalseWhenObjectNotFound() throws Exception {
        ErrorResponse notFound = new ErrorResponse(
                "NoSuchKey",
                "The specified key does not exist.",
                "circleup-media",
                "groups/g1/originals/missing",
                "/circleup-media/groups/g1/originals/missing",
                "req-1",
                "host-1");
        when(minioClient.statObject(any(StatObjectArgs.class)))
                .thenThrow(new ErrorResponseException(notFound, null, null));

        boolean exists = storageService.objectExists("groups/g1/originals/missing");

        assertThat(exists).isFalse();
    }

    @Test
    void throwsStorageExceptionWhenStatFailsWithServerError() throws Exception {
        ErrorResponse serverError = new ErrorResponse(
                "AccessDenied",
                "Access Denied.",
                "circleup-media",
                "groups/g1/originals/abc",
                "/circleup-media/groups/g1/originals/abc",
                "req-2",
                "host-1");
        when(minioClient.statObject(any(StatObjectArgs.class)))
                .thenThrow(new ErrorResponseException(serverError, null, null));

        assertThatThrownBy(() -> storageService.objectExists("groups/g1/originals/abc"))
                .isInstanceOf(StorageException.class);
    }

    @Test
    void generatesPresignedGetUrlWithConfiguredShortExpiry() throws Exception {
        when(minioClient.getPresignedObjectUrl(any(GetPresignedObjectUrlArgs.class)))
                .thenReturn("http://localhost:9000/circleup-media/groups/g1/originals/abc?X-Amz-Expires=300");

        String url = storageService.generatePresignedGetUrl("groups/g1/originals/abc");

        assertThat(url).contains("X-Amz-Expires=300");
        ArgumentCaptor<GetPresignedObjectUrlArgs> captor = ArgumentCaptor.forClass(GetPresignedObjectUrlArgs.class);
        verify(minioClient).getPresignedObjectUrl(captor.capture());
        GetPresignedObjectUrlArgs args = captor.getValue();
        assertThat(args.method()).isEqualTo(Http.Method.GET);
        assertThat(args.bucket()).isEqualTo("circleup-media");
        assertThat(args.object()).isEqualTo("groups/g1/originals/abc");
        assertThat(args.expiry()).isEqualTo(300);
    }

    @Test
    void rejectsInvalidObjectKeysAndExcessiveExpiry() throws Exception {
        assertThatThrownBy(() -> storageService.objectExists("../secret.txt"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> storageService.objectExists("/leading/slash"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> storageService.objectExists("https://evil.example/key"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> storageService.generatePresignedGetUrl("groups/g1/originals/abc", Duration.ofHours(2)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> storageService.generatePresignedGetUrl("groups/g1/originals/abc", Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class);

        verify(minioClient, never()).statObject(any(StatObjectArgs.class));
        verify(minioClient, never()).getPresignedObjectUrl(any(GetPresignedObjectUrlArgs.class));
    }

    @Test
    void generatesPresignedPostUploadWithPolicyFieldsAndSizeRange() throws Exception {
        when(minioClient.getPresignedPostFormData(any(PostPolicy.class)))
                .thenReturn(Map.of(
                        "x-amz-algorithm", "AWS4-HMAC-SHA256",
                        "x-amz-credential", "test-access/20261224/us-east-1/s3/aws4_request",
                        "X-Amz-Date", "20261224T080000Z",
                        "policy", "encoded-policy",
                        "x-amz-signature", "signed-sig"
                ));

        MinioStorageService.PresignedPostUpload upload = storageService.generatePresignedPostUpload(
                "groups/g1/originals/abc",
                "image/jpeg",
                1L,
                10_485_760L,
                Duration.ofSeconds(180)
        );

        assertThat(upload.uploadUrl()).isEqualTo("http://localhost:9000/circleup-media");
        assertThat(storageService.getBucketName()).isEqualTo("circleup-media");
        assertThat(upload.formFields())
                .containsEntry("key", "groups/g1/originals/abc")
                .containsEntry("Content-Type", "image/jpeg")
                .containsEntry("policy", "encoded-policy")
                .containsEntry("x-amz-signature", "signed-sig");

        ArgumentCaptor<PostPolicy> captor = ArgumentCaptor.forClass(PostPolicy.class);
        verify(minioClient).getPresignedPostFormData(captor.capture());
        assertThat(captor.getValue().bucket()).isEqualTo("circleup-media");
    }

    @Test
    void rejectsInvalidPostPolicyInputsAndWrapsMinioFailuresSafely() throws Exception {
        assertThatThrownBy(() -> storageService.generatePresignedPostUpload(
                "groups/g1/originals/abc", "   ", 1L, 1024L, Duration.ofSeconds(120)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> storageService.generatePresignedPostUpload(
                "groups/g1/originals/abc", "image/png", 0L, 1024L, Duration.ofSeconds(120)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> storageService.generatePresignedPostUpload(
                "groups/g1/originals/abc", "image/png", 2048L, 1024L, Duration.ofSeconds(120)))
                .isInstanceOf(IllegalArgumentException.class);

        when(minioClient.getPresignedPostFormData(any(PostPolicy.class)))
                .thenThrow(new MinioException("signing failed"));

        assertThatThrownBy(() -> storageService.generatePresignedPostUpload(
                "groups/g1/originals/secret-object-key",
                "image/png",
                1L,
                10_485_760L,
                Duration.ofSeconds(120)))
                .isInstanceOf(StorageException.class)
                .hasMessageNotContaining("secret-object-key");
    }

    @Test
    void returnsStoredObjectMetadataFromStatObject() throws Exception {
        StatObjectResponse stat = mock(StatObjectResponse.class);
        when(stat.size()).thenReturn(4096L);
        when(stat.contentType()).thenReturn("image/png");
        when(stat.etag()).thenReturn("\"abc123\"");
        when(stat.checksums()).thenReturn(Map.of(Checksum.Algorithm.SHA256, "deadbeef"));
        when(minioClient.statObject(any(StatObjectArgs.class))).thenReturn(stat);

        MinioStorageService.StoredObjectMetadata metadata =
                storageService.statObject("groups/g1/originals/abc");

        assertThat(metadata.sizeBytes()).isEqualTo(4096L);
        assertThat(metadata.contentType()).isEqualTo("image/png");
        assertThat(metadata.etag()).isEqualTo("\"abc123\"");
        assertThat(metadata.checksumSha256()).isEqualTo("deadbeef");
    }

    @Test
    void throwsNotFoundOrStorageExceptionOnStatObjectFailureWithoutLeakingKey() throws Exception {
        ErrorResponse notFound = new ErrorResponse(
                "NoSuchKey",
                "The specified key does not exist.",
                "circleup-media",
                "groups/g1/originals/missing-key",
                "/circleup-media/groups/g1/originals/missing-key",
                "req-1",
                "host-1");
        when(minioClient.statObject(any(StatObjectArgs.class)))
                .thenThrow(new ErrorResponseException(notFound, null, null))
                .thenThrow(new MinioException("MinIO down"));

        assertThatThrownBy(() -> storageService.statObject("groups/g1/originals/missing-key"))
                .isInstanceOf(UploadedObjectNotFoundException.class)
                .hasMessageNotContaining("missing-key");

        assertThatThrownBy(() -> storageService.statObject("groups/g1/originals/secret-key"))
                .isInstanceOf(StorageException.class)
                .hasMessageNotContaining("secret-key");
    }

    @Test
    void signsPresignedUrlsUsingConfiguredPublicEndpointAndRegionWithoutNetworkLookup() {
        MinioProperties splitProps = new MinioProperties();
        splitProps.setEndpoint("http://minio:9000");
        splitProps.setPublicEndpoint("http://public-minio.invalid:9000");
        splitProps.setRegion("us-east-1");
        splitProps.setAccessKey("test-access-key");
        splitProps.setSecretKey("test-secret-key");
        splitProps.setBucket("circleup-media");
        splitProps.setPresignedUrlExpirySeconds(180);

        MinioConfig config = new MinioConfig();
        MinioConfig.MinioPresignClient presignClient = config.minioPresignClient(minioClient, splitProps);
        MinioStorageService splitService = new MinioStorageService(minioClient, presignClient, splitProps);

        String key = "groups/g1/originals/550e8400-e29b-41d4-a716-446655440000";
        MinioStorageService.PresignedPostUpload postUpload = splitService.generatePresignedPostUpload(
                key, "image/png", 1L, 10_485_760L, Duration.ofSeconds(180));
        String getUrl = splitService.generatePresignedGetUrl(key, Duration.ofSeconds(180));

        assertThat(postUpload.uploadUrl()).isEqualTo("http://public-minio.invalid:9000/circleup-media");
        assertThat(postUpload.formFields()).containsKeys("key", "Content-Type", "policy", "x-amz-signature");
        assertThat(getUrl).startsWith("http://public-minio.invalid:9000/circleup-media/" + key);
        assertThat(getUrl).contains("X-Amz-Signature=");
    }
}
