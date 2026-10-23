# Engine I/O shared-memory layout

This document describes the shared memory through which Factory I/O exchanges I/O point values with
Engine I/O clients. It is the compatibility contract for toddysoft-engineio and was derived by analysing
`Engine IO.dll` 1.0.0 from the Factory I/O SDK (Ms-PL, © Real Games). No code from that assembly is
included in this repository; everything here is a description in our own words.

## Kernel objects

| Object       | Name                           | Notes                                       |
|--------------|--------------------------------|---------------------------------------------|
| File mapping | `EngineIO.MemoryMappedFile.ID` | pagefile-backed, read/write, 1,297,152 bytes |
| Mutex        | `EngineIO.Mutex.ID`            | not initially owned                         |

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
| +1     | 8    | unsigned 64-bit hash of the full string (0 for empty)                    |
| +9     | 128  | UTF-16LE payload                                                         |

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

## Original defects that toddysoft-engineio deliberately does not replicate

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

## Measured behaviour

The SDK's samples call 16 ms Factory I/O's "typical update rate". This has not been measured yet;
results from the `rate` demo go here.
