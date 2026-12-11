package tv.dumbtv.home;

/**
 * A small, self-contained damped-spring stepper — real spring physics, not a canned interpolator
 * tween. The real win over a fixed-duration tween: retargeting mid-motion just continues from
 * wherever the spring actually is right now, at its actual current velocity, instead of
 * restarting a new animation on top of an old one or snapping. That matters here specifically
 * because focus on a D-pad can change again before the previous pop finished settling, which a
 * plain ViewPropertyAnimator handles by fighting itself.
 *
 * This is the same idea as androidx.dynamicanimation.animation.SpringAnimation, written by hand
 * instead of taken as a dependency — this project's build has deliberately stayed dependency-free
 * throughout (plain javac, no Gradle), and a damped oscillator is a handful of lines, not worth
 * breaking that for.
 */
final class Spring {
    private final float stiffness;
    private float damping;
    private float value;
    private float velocity;
    private float target;

    /**
     * stiffness: how hard it pulls toward the target (higher = snappier).
     * damping: how much that pull is resisted (lower = more bounce/overshoot, higher = smoother).
     */
    Spring(float stiffness, float damping) {
        this.stiffness = stiffness;
        this.damping = damping;
    }

    /** Jumps straight to a value with zero velocity — for first layout, not for normal motion. */
    void snapTo(float v) {
        value = v;
        velocity = 0f;
        target = v;
    }

    void setTarget(float t) {
        target = t;
    }

    /** Changing damping mid-flight is fine: it only affects the next step, so a spring can bounce
     * on the way in and settle without overshoot on the way out. */
    void setDamping(float d) {
        damping = d;
    }

    float value() {
        return value;
    }

    /** Adds velocity without moving the target — a push, like a breeze on a hanging ornament. */
    void kick(float v) {
        velocity += v;
    }

    boolean isSettled() {
        return Math.abs(value - target) < 0.0015f && Math.abs(velocity) < 0.0015f;
    }

    /** Advances by dtSeconds. Returns false once settled, so the caller knows it can stop
     * driving frames rather than animating forever at an imperceptible amplitude. */
    boolean step(float dtSeconds) {
        float accel = -stiffness * (value - target) - damping * velocity;
        velocity += accel * dtSeconds;
        value += velocity * dtSeconds;
        if (isSettled()) {
            value = target;
            velocity = 0f;
            return false;
        }
        return true;
    }
}
