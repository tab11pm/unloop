"""Interface sounds of Unloop: soft glass, 24 kHz mono, the same format as the capsule sounds.
Usage: python3 design/interface-sounds.py app/src/main/res/raw"""
import math, random, struct, sys, wave
from pathlib import Path

RATE = 24000
TAU = 2 * math.pi


def render(seconds, sample):
    return [sample(i / RATE) for i in range(int(seconds * RATE))]


def low_noise(n, cutoff, seed):
    """One-pole low-passed noise; cutoff(t) in Hz."""
    rnd, y, out = random.Random(seed), 0.0, []
    for i in range(n):
        a = 1 - math.exp(-TAU * cutoff(i / RATE) / RATE)
        y += a * (rnd.uniform(-1, 1) - y)
        out.append(y)
    return out


def tap():
    return render(.07, lambda t: math.exp(-t / .011) * math.sin(TAU * 1480 * t) + .35 * math.exp(-t / .006) * math.sin(TAU * 3170 * t))


def ember():
    """A day leaves the ring: a small glass note with a breath of heat."""
    puff = low_noise(int(.26 * RATE), lambda t: 2600 * math.exp(-t / .05) + 300, 3)
    return render(.26, lambda t: math.exp(-t / .070) * math.sin(TAU * 784 * t) + .42 * math.exp(-t / .040) * math.sin(TAU * 1889 * t)
                  + .16 * math.exp(-t / .022) * math.sin(TAU * 3057 * t) + .5 * math.exp(-t / .03) * puff[min(int(t * RATE), len(puff) - 1)])


def gulp():
    """The coin swallows a day: the pitch drops into it."""
    # The integral of 420*exp(-t/.06)+105 keeps the sweep free of clicks.
    phase = lambda t: TAU * (420 * .06 * (1 - math.exp(-t / .06)) + 105 * t)
    return render(.28, lambda t: math.exp(-t / .085) * (math.sin(phase(t)) + .28 * math.sin(2 * phase(t))) + .12 * math.exp(-t / .02) * math.sin(TAU * 1240 * t))


def rise():
    """Something grows or lifts: air that opens up, with a quiet fifth inside."""
    n = int(.85 * RATE)
    air = low_noise(n, lambda t: 350 + 3300 * (t / .85) ** 2, 8)
    swell = lambda t: math.sin(math.pi * min(t / .85, 1) ** .7) ** 1.6
    return render(.85, lambda t: swell(t) * (1.5 * air[min(int(t * RATE), n - 1)] + .16 * math.sin(TAU * (392 * t + 60 * t * t)) + .10 * math.sin(TAU * (588 * t + 90 * t * t))))


def save(path, data, peak):
    attack, release = int(.002 * RATE), int(.012 * RATE)
    top = max(map(abs, data))
    with wave.open(str(path), 'wb') as w:
        w.setnchannels(1); w.setsampwidth(2); w.setframerate(RATE)
        w.writeframes(b''.join(struct.pack('<h', round(32767 * peak * v / top * min(1, i / attack, (len(data) - 1 - i) / release)))
                               for i, v in enumerate(data)))


if __name__ == '__main__':
    out = Path(sys.argv[1])
    for make, peak in ((tap, .5), (ember, .6), (gulp, .72), (rise, .42)):
        save(out / f'ui_{make.__name__}.wav', make(), peak)
