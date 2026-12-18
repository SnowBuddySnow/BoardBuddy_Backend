// Generated from the backend code registry. Do not edit.
export const publicFlagKeys = ["apple-sign-in", "cleaning-draw", "season-guest-self-booking", "season-late-application"] as const;
export type PublicFlagKey = typeof publicFlagKeys[number];
// Missing keys during rolling deployments are evaluated as false.
export type PublicFlags = Readonly<Partial<Record<PublicFlagKey, boolean>>>;
