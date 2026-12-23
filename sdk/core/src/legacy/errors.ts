import { MokshaError } from "../errors.js";

/** @deprecated The former name of `MokshaError`, kept so existing imports still work. */
export const HackletError = MokshaError;
/** @deprecated Use `MokshaError`. */
export type HackletError = MokshaError;
