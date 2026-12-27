package com.circleup.media_service.entity;

import com.circleup.media_service.repository.MediaAssetRepository;
import jakarta.persistence.Column;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.LockModeType;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.parser.PartTree;

import static org.assertj.core.api.Assertions.assertThat;

class MediaAssetScanMappingTest {

    @Test
    void scanStatusEnumMatchesExpectedLifecycleValues() {
        assertThat(ScanStatus.values()).containsExactly(
                ScanStatus.PENDING,
                ScanStatus.SCANNING,
                ScanStatus.CLEAN,
                ScanStatus.INFECTED,
                ScanStatus.FAILED
        );
    }

    @Test
    void mediaAssetHasExpectedDefaultsAndScanAccessors() {
        MediaAsset asset = new MediaAsset();
        Instant now = Instant.now();

        assertThat(asset.getScanStatus()).isEqualTo(ScanStatus.PENDING);
        assertThat(asset.getScanAttempts()).isZero();
        assertThat(asset.getScanResult()).isNull();
        assertThat(asset.getScanError()).isNull();
        assertThat(asset.getScannedAt()).isNull();

        asset.setScanStatus(ScanStatus.INFECTED);
        asset.setScanResult("Eicar-Signature");
        asset.setScanError("Threat found");
        asset.setScanAttempts(1);
        asset.setScannedAt(now);

        assertThat(asset.getScanStatus()).isEqualTo(ScanStatus.INFECTED);
        assertThat(asset.getScanResult()).isEqualTo("Eicar-Signature");
        assertThat(asset.getScanError()).isEqualTo("Threat found");
        assertThat(asset.getScanAttempts()).isEqualTo(1);
        assertThat(asset.getScannedAt()).isEqualTo(now);
    }

    @Test
    void mediaAssetScanColumnAnnotationsMatchV2Migration() throws NoSuchFieldException {
        Field scanStatusField = MediaAsset.class.getDeclaredField("scanStatus");
        Enumerated enumerated = scanStatusField.getAnnotation(Enumerated.class);
        Column scanStatusColumn = scanStatusField.getAnnotation(Column.class);
        assertThat(enumerated).isNotNull();
        assertThat(enumerated.value()).isEqualTo(EnumType.STRING);
        assertThat(scanStatusColumn.name()).isEqualTo("scan_status");
        assertThat(scanStatusColumn.nullable()).isFalse();
        assertThat(scanStatusColumn.length()).isEqualTo(30);

        Column scanResultColumn = MediaAsset.class.getDeclaredField("scanResult").getAnnotation(Column.class);
        assertThat(scanResultColumn.name()).isEqualTo("scan_result");
        assertThat(scanResultColumn.nullable()).isTrue();
        assertThat(scanResultColumn.length()).isEqualTo(255);

        Column scanErrorColumn = MediaAsset.class.getDeclaredField("scanError").getAnnotation(Column.class);
        assertThat(scanErrorColumn.name()).isEqualTo("scan_error");
        assertThat(scanErrorColumn.nullable()).isTrue();
        assertThat(scanErrorColumn.columnDefinition()).isEqualTo("TEXT");

        Column scanAttemptsColumn = MediaAsset.class.getDeclaredField("scanAttempts").getAnnotation(Column.class);
        assertThat(scanAttemptsColumn.name()).isEqualTo("scan_attempts");
        assertThat(scanAttemptsColumn.nullable()).isFalse();

        Column scannedAtColumn = MediaAsset.class.getDeclaredField("scannedAt").getAnnotation(Column.class);
        assertThat(scannedAtColumn.name()).isEqualTo("scanned_at");
        assertThat(scannedAtColumn.nullable()).isTrue();
    }

    @Test
    void mediaAssetRepositoryDerivedQueriesParseAgainstMediaAssetFields() throws NoSuchMethodException {
        List<Method> derivedMethods = Arrays.stream(MediaAssetRepository.class.getDeclaredMethods())
                .filter(m -> !m.isAnnotationPresent(Query.class))
                .toList();
        assertThat(derivedMethods).hasSize(7);

        for (Method method : derivedMethods) {
            PartTree tree = new PartTree(method.getName(), MediaAsset.class);
            assertThat(tree).isNotNull();
        }

        Method lockMethod = MediaAssetRepository.class.getDeclaredMethod("findByIdForUpdate", java.util.UUID.class);
        assertThat(lockMethod.getAnnotation(Lock.class).value()).isEqualTo(LockModeType.PESSIMISTIC_WRITE);
    }
}
