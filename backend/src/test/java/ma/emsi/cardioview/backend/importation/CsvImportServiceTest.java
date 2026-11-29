package ma.emsi.cardioview.backend.importation;

import ma.emsi.cardioview.backend.csv.CsvValidationService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class CsvImportServiceTest {
    private final ImportTransactionService transaction = mock(ImportTransactionService.class);
    private final CsvImportService service = new CsvImportService(new CsvValidationService(), transaction);

    @Test
    void blockedFileNeverCallsPersistence() {
        for (String csv : new String[]{"Time [s],PULSE\n0,94\n", "Time [s],HR\n2,94\n1,95\n"}) {
            var receipt = service.importLocalCsv(new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)), "test.csv", null);
            assertThat(receipt.status()).isEqualTo(CsvImportReceipt.Status.REJECTED);
            assertThat(receipt.rowsInserted()).isZero();
            assertThat(receipt.seanceId()).isNull();
        }
        verifyNoInteractions(transaction);
    }

    @Test
    void forwardsExactlyValidatedBytesAndOriginalIndices() throws Exception {
        byte[] original = "\uFEFFTime [s],HR\r\n0,94\r\n1,\r\n2,95\r\n".getBytes(StandardCharsets.UTF_8);
        when(transaction.persist(any(), eq(42L))).thenAnswer(call -> {
            ValidatedImport request = call.getArgument(0);
            return new CsvImportReceipt(CsvImportReceipt.Status.IMPORTED, 7L, 42L, request.filename(),
                    request.sha256(), 2, request.validation().report());
        });
        var receipt = service.importCsv(new ByteArrayInputStream(original), "C:\\uploads\\data.csv", "urn:test", 42L);
        assertThat(receipt.rowsInserted()).isEqualTo(2);
        var captor = ArgumentCaptor.forClass(ValidatedImport.class);
        verify(transaction).persist(captor.capture(), eq(42L));
        var request = captor.getValue();
        assertThat(request.filename()).isEqualTo("data.csv");
        assertThat(request.sourceReference()).isEqualTo("urn:test");
        assertThat(request.content()).isEqualTo(original);
        assertThat(request.sha256()).isEqualTo(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(original)));
        assertThat(request.validation().acceptedRows()).extracting(row -> row.sourceIndex()).containsExactly(0L, 2L);
    }

    @Test
    void readFailureDoesNotCreateAnything() {
        var receipt = service.importLocalCsv(new InputStream() {
            @Override public int read() throws IOException { throw new IOException("constructed"); }
        }, "test.csv", null);
        assertThat(receipt.status()).isEqualTo(CsvImportReceipt.Status.REJECTED);
        verifyNoInteractions(transaction);
    }

    @Test
    void existingCreatorIsRequiredOnNormalEntryPoint() {
        assertThatThrownBy(() -> service.importCsv(InputStream.nullInputStream(), "test.csv", null, null))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(transaction);
    }

    @Test
    void invalidMetadataNeverCallsPersistence() {
        assertThatThrownBy(() -> service.importLocalCsv(InputStream.nullInputStream(), "", null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.importLocalCsv(InputStream.nullInputStream(), "test.csv", "bad\nreference"))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(transaction);
    }
}
