import type { CallDetails, ErrorCode } from "@moksha/contracts";

/** An error the host or the SDK reports, with one of the shared error codes. */
export class MokshaError extends Error {
  readonly code: ErrorCode;
  /** For a page call: how far the call got before it failed. */
  readonly details?: CallDetails;
  constructor(code: ErrorCode, message: string, details?: CallDetails) {
    super(message);
    this.name = "MokshaError";
    this.code = code;
    if (details) this.details = details;
  }
}
