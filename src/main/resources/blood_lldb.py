"""Bounded LLDB summaries for Blood 0.0.23, 0.0.27, 0.0.28, 0.0.29 and 0.0.30 on 64-bit little-endian targets."""
import json
import lldb


def _word(raw, start):
    return int.from_bytes(raw[start:start + 8], "little")


def _integer(name, raw):
    if name in ("u8", "u16", "u32", "u64", "i8", "i16", "i32", "i64"):
        size = int(name[1:]) // 8
        if len(raw) >= size:
            return str(int.from_bytes(raw[:size], "little", signed=name.startswith("i")))
    if name == "bool" and raw and raw[0] in (0, 1):
        return ("false", "true")[raw[0]]
    return None


def _read(process, address, size):
    if not size:
        return b""
    if address == 0 or size > 256:
        return None
    error = lldb.SBError()
    data = process.ReadMemory(address, size, error)
    return data if error.Success() and len(data) == size else None


def describe(name, raw, process):
    if name == "str" and len(raw) == 24:
        if raw[23] & 128:
            length = raw[23] & 127
            if length > 23:
                return None
            data = raw[:length]
        else:
            length = _word(raw, 8)
            data = _read(process, _word(raw, 0), min(length, 256))
        if data is None:
            return None
        text = data.decode("utf-8", errors="replace")
        return json.dumps(text + ("…" if length > len(data) else ""), ensure_ascii=False)
    if ((name.startswith("Vec_") or name == "buf") and len(raw) == 24 or
            name.startswith("Map_") and len(raw) == 128):
        length, capacity = _word(raw, 8), _word(raw, 16)
        if length > capacity or capacity > 2**48:
            return None
        result = "len = %d, cap = %d" % (length, capacity)
        item = name[4:]
        if name.startswith("Vec_") and _integer(item, bytes(8)) is not None:
            size = 1 if item == "bool" else int(item[1:]) // 8
            data = _read(process, _word(raw, 0), size * min(length, 8))
            if data is not None:
                values = [_integer(item, data[i:i+size]) for i in range(0, len(data), size)]
                if None not in values:
                    return "[" + ", ".join(values + (["…"] if length > 8 else [])) + "]  " + result
        return result
    if name.startswith("Option_") and len(raw) == 16 and name[7:] in ("u64", "i64"):
        tag = _word(raw, 0)
        if tag == 0:
            return "None"
        if tag == 1:
            return "Some(" + _integer(name[7:], raw[8:]) + ")"
    return None


def summary(value, _internal):
    target = value.GetTarget()
    if target.GetAddressByteSize() != 8 or target.GetByteOrder() != lldb.eByteOrderLittle:
        return None
    if value.GetByteSize() not in (16, 24, 128):
        return None
    return describe(value.GetTypeName(), bytes(value.GetData().uint8), value.GetProcess())


def __lldb_init_module(debugger, _internal):
    debugger.HandleCommand(
        "type summary add -x '^(str|Vec_.+|Map_.+|Option_[ui]64|buf)$' -e -F "
        + __name__ + ".summary")
