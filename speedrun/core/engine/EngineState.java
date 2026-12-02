package speedrun.core.engine;

/** The execution state shown on the panel's badge. */
public enum EngineState {
    /** No run loaded or started. */
    IDLE,
    /** Speedrun world: setting up (or resetting) the run through the game's speedrun panel. */
    LAUNCH,
    /** Checking (and banking for) the route's requirements; the clock hasn't started. */
    SETUP,
    /** Walking (web-walk or a walk toward an interaction target). */
    PATHING,
    /** An interaction was just sent. */
    INTERACTING,
    /** Answering or skipping dialogue. */
    DIALOGUE,
    /** Waiting for the game: animation, cutscene, a verify condition or a tick wait. */
    WAITING_STATE,
    /** Retrying after a timeout, failed precondition, missing target or interruption. */
    RECOVERING,
    /** Paused by the user, a MANUAL step, or after a failure. */
    PAUSED,
    /** The route finished. */
    FINISHED,
    /** Out of retries: the run stopped. */
    FAILED
}
