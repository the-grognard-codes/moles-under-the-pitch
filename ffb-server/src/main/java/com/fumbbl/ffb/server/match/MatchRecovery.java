package com.fumbbl.ffb.server.match;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;

import java.sql.SQLException;
import java.util.List;

/** Application inputs for recovery. A receipt can settle a request without a playable checkpoint. */
interface MatchRecovery {
    /** Only fixed contract names and known recovery codes may reach the operator log. */
    enum Contract {
        PREPARATION, CHECKPOINT, RECEIPT, RECORD, RESULT;

        MatchService.Failure rejected(MatchService.Failure failure) {
            if (failure.recoveryFailure())
                System.getLogger("com.fumbbl.ffb.server.match.persistence").log(System.Logger.Level.WARNING,
                    "Recovery rejected contract={0} code={1}", name(), failure.code);
            return failure;
        }
    }

    interface Checkpoint {
        long generation();
        int revision();
        long snapshotBytes();
        JsonObject payload();
        List<MatchRecordHistory.TurnIndexEntry> turns();
        boolean incompatible();
        boolean terminal();
        long playableUntil();
        String digest();
        Receipt receipt();

        default void requireOpen(int expected, long now) {
            if (terminal()) throw new MatchService.Failure("MATCH_COMPLETED");
            if (playableUntil() <= now) throw new MatchService.Failure("MATCH_ABANDONED");
            if (revision() != expected) throw new MatchService.Failure("STALE_REVISION");
        }
    }

    interface Receipt {
        String fingerprint();
        int revision();
        String code();
        String errors();

        default void check(JsonObject request, String fingerprint) {
            if (!fingerprint.equals(fingerprint())) throw new MatchService.Failure("REQUEST_ID_REUSED");
            boolean refused = "ILLEGAL_SETUP".equals(code());
            String operation = request.get("operation").asString();
            long expected = request.get("expectedRevision").asInt();
            if (refused && !"confirm".equals(operation) && !"action".equals(operation)
                || revision() != expected + (refused || SetupApplication.SAVE_RESUME_OPERATIONS.contains(operation) ? 0 : 1))
                throw new MatchService.Failure("RECOVERY_CORRUPT");
        }

        default JsonObject decorate(JsonObject reply) {
            reply.add("acceptedRevision", revision());
            if (errors() != null) reply.add("setupErrors", JsonArray.readFrom(errors()));
            return reply;
        }
    }

    Receipt receipt(String id, String actor, String requestId) throws SQLException;

    void verifyResident(MatchDocument document, MatchRulesResolver resolver, long generation, int expected, long now)
        throws SQLException;

    /** Compare the committed records and frames to the checkpoint before explicit closure. */
    void verifyBaseline(String id, Checkpoint state) throws SQLException;
}
