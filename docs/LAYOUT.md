# Engine I/O shared-memory layout

This document describes the shared memory through which Factory I/O exchanges I/O point values with
Engine I/O clients. It is the compatibility contract for toddysoft-simulation-bridge-factoryio-engineio and was derived by analysing
`Engine IO.dll` 1.0.0 from the Factory I/O SDK (Ms-PL, © Real Games). No code from that assembly is
included in this repository; everything here is a description in our own words.

## Kernel objects

| Object       | Name                           | Notes                                        |
|--------------|--------------------------------|----------------------------------------------|
| File mapping | `EngineIO.MemoryMappedFile.ID` | pagefile-backed, read/write, 1,297,152 bytes |
| Mutex        | `EngineIO.Mutex.ID`            | not initially owned                          |

- Neither name has a `Global\` or `Local\` prefix, so both live in the **session-local** namespace.
  A client must run in the same Windows session as Factory I/O (a Windows service in session 0
  can't see them).
- Both objects are **created or opened** by whichever process comes first. Start order between
  Factory I/O and clients doesn't matter. A client started first sees zeros until Factory I/O
  attaches.
- The original library waits up to **1000 ms** for the mutex on every update or clear, and does
  nothing if the wait times out.
- There is **no header, magic number or version field**. The only way to detect an incompatible
  layout is a size mismatch.

## Overall layout

All values are little-endian, packed, with no padding or alignment.

```
offset 0         Inputs   group  (432,384 bytes)
offset 432,384   Outputs  group  (432,384 bytes)
offset 864,768   Memories group  (432,384 bytes)
total            1,297,152 bytes
```

The original's `MemoryType` enum is ordered `Memory = 0, Input = 1, Output = 2`. That is **not** the
order in memory; the memory order is Inputs, Outputs, Memories.

## Blocks within a group

Each group holds one block per data type, in this order:

| # | Type     | Count | Value bytes                         | Element bytes | Block bytes | Block offset in group |
|---|----------|-------|-------------------------------------|---------------|-------------|-----------------------|
| 0 | bit      | 512   | 1 (written 0/1, read as ≠ 0)        | 138           | 70,656      | 0                     |
| 1 | byte     | 256   | 1 (unsigned)                        | 138           | 35,328      | 70,656                |
| 2 | short    | 256   | 2 (signed)                          | 139           | 35,584      | 105,984               |
| 3 | int      | 256   | 4 (signed)                          | 141           | 36,096      | 141,568               |
| 4 | long     | 256   | 8 (signed)                          | 145           | 37,120      | 177,664               |
| 5 | float    | 256   | 4 (IEEE 754 single)                 | 141           | 36,096      | 214,784               |
| 6 | double   | 256   | 8 (IEEE 754 double)                 | 145           | 37,120      | 250,880               |
| 7 | string   | 256   | 137 (string record, see below)      | 274           | 70,144      | 288,000               |
| 8 | DateTime | 256   | 8 (.NET ticks)                      | 145           | 37,120      | 358,144               |
| 9 | TimeSpan | 256   | 8 (.NET ticks, signed)              | 145           | 37,120      | 395,264               |

Group size: 432,384 bytes.

Every **element** (I/O point) is a name followed by its value:

```
element offset = group offset + block offset + address × element bytes
+0     name   (137-byte string record)
+137   value  (value bytes as above)
```

## String record (137 bytes)

Used for every point's name and for string values.

| Offset | Size | Content                                                                 |
|--------|------|-------------------------------------------------------------------------|
| +0     | 1    | payload length in **bytes** of UTF-16LE text, capped at 128 (0 = empty) |
| +1     | 8    | unsigned 64-bit hash of the full string (0 for empty)                   |
| +9     | 128  | UTF-16LE payload                                                        |

- Maximum length: 64 UTF-16 code units (128 bytes).
- Hash, computed over the UTF-16 code units `c` of the string with 64-bit wrap-around:

  ```
  h = 3074457345618258791
  for each code unit c:  h = (h + c) * 3074457345618258799
  ```

- When writing, the original writes only `length` payload bytes. **Unused payload bytes are not
  cleared**, so they keep whatever an earlier, longer string left behind.
- When reading, a length byte above 128 is treated as 128. The original skips decoding if the
  stored hash matches the hash of the string it already holds.

## Date and time values

- **DateTime**: .NET `DateTime.Ticks`, the number of 100 ns intervals since 0001-01-01T00:00:00,
  with no time zone information. Valid range is 0 to 3,155,378,975,999,999,999.
- **TimeSpan**: .NET ticks (100 ns), signed 64-bit.

## Names

Names are stored in shared memory, and Factory I/O writes its tag names there. An empty name marks
an unused point. Clients may also write names, for example for the Memories group.

## Synchronization semantics of the original

On every update, while holding the mutex, for each point of each block the client has used:

1. If the point was modified locally since the last update (a name or value set to a *different*
   value by .NET equality), write the modified part(s) into shared memory. That point is not read
   back in this update, so the local write wins.
2. Otherwise, read name and value and remember which points changed.

After releasing the mutex, the original raises, per group (Inputs, Outputs, Memories), a "names
changed" and then a "values changed" notification listing the changed points.

A block is only synchronized once the client has used it. A "clear" resets every used block's
names and values to empty/zero in shared memory.

## Original defects that toddysoft-simulation-bridge-factoryio-engineio deliberately does not replicate

- Setting a string *value* shorter than 64 characters throws (its clip does an unconditional
  `Substring(0, 64)`).
- Each event keeps only the last subscriber (the event adders assign instead of combining).
- A mutex timeout makes update and clear silently do nothing.
- Fetching a point can trigger a hidden full update.

## Reserved addresses

| Group   | Type  | Address | Meaning      |
|---------|-------|---------|--------------|
| Inputs  | bit   | 496     | Running      |
| Inputs  | bit   | 497     | Paused       |
| Inputs  | bit   | 498     | Reset        |
| Inputs  | float | 240     | Time Scale   |
| Outputs | bit   | 496     | Run          |
| Outputs | bit   | 497     | Pause        |
| Outputs | bit   | 498     | Reset        |
| Outputs | int   | 240     | Camera Index |

## The same points over the Web API

Factory I/O's Web API (used by the `factory-io-web` PLC4X driver) reports the same input and output
points of type bit, int and float, with the same addresses as this layout (checked for the Filling
Tank scene; the reserved points appear as tags named e.g. `FACTORY I/O (Running)`). It has no
Memories and none of the other types.

## Measured behaviour

The SDK's samples call 16 ms Factory I/O's "typical update rate". Measured: **16.97 ms median**
(about 59 Hz) on a machine where Factory I/O renders smoothly, which matches one exchange per frame
at 60 FPS. On a VM without a GPU, where Factory I/O rendered at about 2 FPS, values changed only
every 580–700 ms. Real Games recommends about 60 FPS for stable physics.

### Test setup (2026-10-23/24)

| Machine      | Details                                                                                                                                                           |
|--------------|-------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| Parallels VM | Windows on ARM in Parallels (Apple Silicon) with 3D acceleration; Factory I/O runs smoothly, x64 emulated; native ARM64 JVM (Microsoft Build of OpenJDK 25.0.4.1) |
| Intel VM     | Windows x64 VM on Proxmox (Intel), no GPU passthrough, ~2 FPS ("Low performance")                                                                                 |
| First run    | Machine not recorded (the first `rate` run, "Buffer Vel." scene)                                                                                                  |

Java 25, Factory I/O trial, driver set to **None** in all scenes. `./mvnw verify`, including the
Windows-only tests, passes on both the Intel VM (x64) and the Parallels VM (ARM64).

### Functional results (Intel VM)

- `WindowsSharedMemoryTest` passes on real Windows (7 tests, none skipped): create-or-open, lock
  timeout, abandoned mutex, foreign-thread unlock, size check, use after close, no allocation.
- **Names:** Factory I/O's tag names are read correctly (SDK Read Sample: inputs bit 0 is named
  "At entry 2"), so the string record and hash format match.
- **Bit input:** Diffuse Sensor 1 (inputs bit 0) reads `true`/`false` as a box blocks it; the
  `events` demo reports each edge.
- **Bit output:** toggling outputs bit 0 starts and stops the roller conveyor (SDK Write Sample).
- **Float output:** writing 5.0 to "Fill valve" (outputs float 0, Filling Tank scene) opens the
  valve and the level rises. With the driver set to None, Factory I/O doesn't reset outputs.
- **Float input:** "Level meter" (inputs float 0) published a new value only every **580–700 ms**,
  irregular and not monotonic (the water surface sloshes), about once per rendered frame at ~2 FPS.
  The first level change came ~12 s after the valve opened.

### Step period (Parallels VM)

Filling Tank scene in Play, `rate --duration 30` (1 kHz polling) started first, then the fill valve
opened (by hand in Factory I/O): "Level meter" (inputs float 0) changed 1,365 times in 30 s, with a
**median interval of 16.97 ms** (minimum 7.43 ms). The FPS shown by Factory I/O was not recorded.

- One change per frame at 60 FPS would be 16.67 ms; the measured median is within 0.3 ms of it.
  Together with the 2 FPS observation on the Intel VM, Factory I/O evidently exchanges with Engine I/O
  **once per rendered frame**, so the update rate follows the frame rate.
- The minimum of 7.4 ms shows frame-to-frame jitter (plus up to 1 ms from our polling interval).
- 1,365 changes are about 45 per second, not 60: on some frames the level value did not change.

### Lock timing (`rate` demo, all 30 blocks synced)

Times in µs. "Hold" is how long our `update()` holds the mutex (writing dirty points and copying and
diffing all 1,297,152 bytes); "wait" is how long it waited to get the mutex.

| Machine                     | Polls/s | Wait p50 | Wait p99 | Wait max | Hold p50 | Hold p99 | Hold max |
|-----------------------------|--------:|---------:|---------:|---------:|---------:|---------:|---------:|
| First run                   |   1,000 |      0.4 |      6.4 |  243,377 |     31.4 |    3,065 |  268,589 |
| Parallels VM, scene running |   1,000 |      0.6 |     63.6 |      855 |     28.5 |      123 |    1,869 |
| Intel VM                    |   1,000 |      0.5 |      6.7 |   19,335 |     31.6 |      111 |   26,152 |
| Intel VM                    |   1,000 |      0.5 |      7.4 |   31,746 |     32.6 |      147 |   32,269 |
| Intel VM                    |  10,000 |      0.4 |      1.3 |   13,181 |     31.0 |       55 |   33,439 |
| Intel VM, Factory I/O idle  |  10,000 |      0.4 |      1.3 |   14,167 |     31.1 |       55 |   92,731 |
| Intel VM                    |  10,000 |      0.4 |      1.3 |   25,476 |     31.0 |       56 |   36,170 |

No timeouts and no abandoned mutex in any run.

- A full update costs about **30 µs** on every machine. The long tails on the Intel VM (maxima of
  tens of ms) come from the VM descheduling the thread. On the Parallels VM the maximum hold was only
  1.9 ms; its higher wait p99 (64 µs) is the real contention with a Factory I/O exchanging 60 times a
  second.
- The hold p99 stays well under the 0.5 ms target on all machines except the first run.
- The share of time a client holds the mutex is poll rate × hold time: about 3 % at 1 kHz, but
  **31 % at 10 kHz**, during which Factory I/O has to wait. Clients should poll at a few hundred Hz
  at most.

### Exchange period from mutex contention (secondary method)

The `rate` demo also records polls that waited longer than `--contention-us`, assuming they collided
with Factory I/O holding the mutex, and estimates the period of those collisions. The analog-sensor
method above is the reliable one; this one needs no changing value but is easily fooled by noise.

- Intel VM, threshold 5 µs: the result was the same with Factory I/O idle (547 of 298,806 polls
  contended) as with a scene running (451 of 299,674). At 5 µs that is interrupt and scheduling
  noise on our side, not Factory I/O, so the default threshold is now **20 µs**.
- Intel VM, 20 µs, scene running at ~2 FPS: 89 contended polls (wait p50 164 µs), gaps clustered at
  632–647 ms, matching the Level meter's interval there.
- Parallels VM, 5 µs, 1 kHz polling, scene running at full speed: 1,194 distinct contended moments.
  The gaps between them showed a clear cluster at **16.5–17.0 ms** (50 gaps) next to noise at 1–3.5
  ms, consistent with the Level meter.
- The first estimator (most common gap between consecutive contended moments) picked the noise just
  above 1 ms in every run and reported nonsense such as "1.03 ms". It was replaced by one that
  histograms the differences between all pairs of contended moments from 2 ms on, scores each bin
  against its local background and accepts a shorter period only if its multiples are peaked too.
  On synthetic data it finds the period reliably when most of Factory I/O's acquisitions are caught,
  even against three times as many noise events; with sparse hits and bursty noise it can still be
  confidently wrong. It has not been rerun on Windows yet.

Real Games describes the I/O exchange with PLC drivers as asynchronous to the simulation; whether
the per-frame exchange observed here is the same mechanism is unknown.

### Still to measure

- The FPS shown by Factory I/O during the step-period run, and the step period at other frame rates.
- Factory I/O's own lock hold time (the contended waits only bound it).
- The new contention estimator on Windows, with `--interval-us 100`, scene running and idle.
