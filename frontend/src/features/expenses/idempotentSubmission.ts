import { generateIdempotencyKey } from './expenseValidation';

export interface IdempotentSubmissionController {
  run: <T>(execute: (idempotencyKey: string) => Promise<T>) => Promise<{ skipped: boolean; result?: T }>;
  invalidate: () => void;
  isInFlight: () => boolean;
  currentKey: () => string | null;
}

/**
 * Coordinates single-flight submission protection and logical Idempotency-Key reuse across retries.
 */
export function createIdempotentSubmissionController(prefix: string): IdempotentSubmissionController {
  let logicalKey: string | null = null;
  let inFlight = false;

  return {
    async run<T>(execute: (idempotencyKey: string) => Promise<T>) {
      if (inFlight) {
        return { skipped: true };
      }

      if (!logicalKey) {
        logicalKey = generateIdempotencyKey(prefix);
      }
      const keyForAttempt = logicalKey;

      inFlight = true;
      try {
        const result = await execute(keyForAttempt);
        logicalKey = null;
        return { skipped: false, result };
      } finally {
        inFlight = false;
      }
    },

    invalidate() {
      logicalKey = null;
    },

    isInFlight() {
      return inFlight;
    },

    currentKey() {
      return logicalKey;
    },
  };
}
