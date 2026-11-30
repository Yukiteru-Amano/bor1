package dev.borya;

/** Настроение Бори. Влияет на выбор реплик и на то, как он держится рядом. */
public final class Mood {
    public float fear, joy, bored, tired;

    public void scare(float v) { fear = Math.min(1f, fear + v); bored = 0f; }
    public void cheer(float v) { joy = Math.min(1f, joy + v); bored = Math.max(0f, bored - 0.3f); }
    public void poke() { bored = Math.max(0f, bored - 0.4f); }

    /** Раз в секунду. */
    public void second(long sessionMin, int hour) {
        fear = Math.max(0f, fear - 0.012f);
        joy = Math.max(0f, joy - 0.006f);
        bored = Math.min(1f, bored + 0.004f);
        float t = Math.min(0.7f, sessionMin / 300f);
        if (hour >= 1 && hour < 6) t += 0.3f;
        tired = Math.min(1f, t);
    }

    public String dominant() {
        if (fear > 0.4f) return "scared";
        if (joy > 0.5f) return "happy";
        if (tired > 0.6f) return "tired";
        if (bored > 0.55f) return "bored";
        return "neutral";
    }
}
