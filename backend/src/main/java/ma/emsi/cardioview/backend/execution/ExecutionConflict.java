package ma.emsi.cardioview.backend.execution;

final class ExecutionConflict extends RuntimeException {
    private final String code;

    ExecutionConflict(String code, String message) {
        super(message);
        this.code = code;
    }

    String code() {
        return code;
    }
}
