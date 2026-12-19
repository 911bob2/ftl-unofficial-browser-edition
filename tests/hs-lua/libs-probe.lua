-- Test script of Lua 5.3's io, os, debug and package/require as a mod script gets them, run by tests/hs-lua/libs.mjs,
-- which compares its rows with the original Hyperspace 1.23.2's values (libs-native.txt). Inert until LIBS_PROBE.run().
-- Each row goes to LIBS_PROBE.sink:  lb|<case>|<values...>
-- Files are made with libs_probe_ names in the working folder (the runtime's private folder) and removed at the end.
-- An exe folder in package.path is shown as '!'.
LIBS_PROBE = LIBS_PROBE or {}
local G = LIBS_PROBE

local function fmt(v)
    if type(v) == 'number' then
        if v ~= v then return 'nan' end
        if math.type(v) == 'integer' then return string.format('%d', v) end
        if v == math.floor(v) and math.abs(v) < 1e15 then return string.format('%d.0', math.floor(v)) end
        return string.format('%.6g', v)
    end
    if type(v) == 'userdata' then return 'userdata:' .. (io.type(v) or '?') end
    if type(v) == 'function' or type(v) == 'table' or type(v) == 'thread' then return type(v) end
    return tostring(v)
end
local exeDir = nil
local function clean(s)
    s = tostring(s)
    if exeDir and #exeDir > 1 then
        local i = 1
        while true do
            local a, b = s:find(exeDir, i, true)
            if not a then break end
            s = s:sub(1, a - 1) .. '!' .. s:sub(b + 1)
            i = a + 1
        end
    end
    return (s:gsub('\r', '\\r'):gsub('\n', '\\n'))
end
local function row(...)
    local values = {}
    for i = 1, select('#', ...) do values[i] = clean(fmt((select(i, ...)))) end
    local line = table.concat(values, '|')
    -- the host collects each row through G.sink
    if G.sink then G.sink(line) end
end
-- every result of f(...) after pcall: ok flag, then the values (n of them)
local function res(case, f, ...)
    local r = table.pack(pcall(f, ...))
    local out, n = { 'lb', case, r[1] and 'ok' or 'err' }, 3
    for i = 2, r.n do n = n + 1; out[n] = r[i] end
    row(table.unpack(out, 1, n))
    return r[1], r[2], r[3], r[4]
end
local function quiet(f, ...) local ok, a, b = pcall(f, ...) if ok then return a, b end return nil end

local A, B, C, M = 'libs_probe_a.txt', 'libs_probe_b.txt', 'LIBS_PROBE_Case.txt', 'libs_probe_mod'
local function cleanup()
    for _, n in ipairs({ A, B, C, 'libs_probe_n.txt', 'libs_probe_mod.lua', 'libs_probe_bin.lua', 'libs_probe_held.txt', 'libs_probe_held2.txt' }) do pcall(os.remove, n) end
end

local function files()
    res('open-missing', io.open, 'libs_probe_missing.txt')
    res('open-missing-r', io.open, 'libs_probe_missing.txt', 'r')
    res('open-mode-bad', io.open, A, 'rx')
    res('open-mode-plus-bad', io.open, A, 'r+b+')
    res('open-nodir', io.open, 'libs_probe_nodir/x.txt', 'w')
    res('open-nodir-bs', io.open, 'libs_probe_nodir\\x.txt', 'w')
    res('open-badchar', io.open, 'libs_probe_a?.txt', 'w')
    res('open-empty', io.open, '', 'r')
    local f = io.open(A, 'w')
    row('lb', 'open-w', type(f), io.type(f), tostring(f):match('^file %(') and 'file (...)' or tostring(f))
    res('write-returns-self', function() return f:write('hello\n', 42, ' ', 1.5, '\n') == f end)
    res('write-bad', function() return f:write({}) end)
    res('seek-cur', function() return f:seek('cur') end)
    res('seek-set', function() return f:seek('set') end)
    res('seek-end', function() return f:seek('end') end)
    res('seek-neg', function() return f:seek('set', -1) end)
    res('seek-badopt', function() return f:seek('bad') end)
    res('setvbuf-no', function() return f:setvbuf('no') end)
    res('setvbuf-full', function() return f:setvbuf('full', 1024) end)
    res('setvbuf-line', function() return f:setvbuf('line') end)
    res('flush', function() return f:flush() == f end)
    res('read-on-w', function() return f:read('l') end)
    res('close', function() return f:close() end)
    res('io.type-closed', io.type, f)
    res('tostring-closed', tostring, f)
    res('write-closed', function() return f:write('x') end)
    res('close-twice', function() return f:close() end)
    res('io.type-num', io.type, 42)
    f = io.open(A, 'r')
    res('read-l', function() return f:read('l') end)
    res('read-n2', function() return f:read('n', 'n') end)
    res('read-L', function() return f:read('L') end)
    res('read-a', function() return f:read('a') end)
    res('read-a-eof', function() return f:read('a') end)
    res('read-l-eof', function() return f:read('l') end)
    res('read-0-eof', function() return f:read(0) end)
    res('seek-set-2', function() return f:seek('set', 2) end)
    res('read-3', function() return f:read(3) end)
    res('read-0', function() return f:read(0) end)
    res('read-star-l', function() return f:read('*l') end)
    res('read-badfmt', function() return f:read('x') end)
    res('write-on-r', function() return f:write('x') end)
    res('seek-end-r', function() return f:seek('end') end)
    f:close()
    -- numbers
    f = io.open('libs_probe_n.txt', 'w'); f:write('0x1F 1e2 -3 .5 7. 1e 99999999999999999999 abc'); f:close()
    f = io.open('libs_probe_n.txt')
    res('read-numbers', function() return f:read('n', 'n', 'n', 'n', 'n') end)
    res('read-number-bad', function() return f:read('n') end)
    res('read-after-bad', function() return f:read('a') end)
    f:close()
    f = io.open('libs_probe_n.txt', 'w'); f:write('1\n2\n\n3'); f:close()
    local lines = {}
    for l in io.lines('libs_probe_n.txt') do lines[#lines + 1] = '[' .. l .. ']' end
    row('lb', 'io.lines', #lines, table.concat(lines, ','))
    lines = {}
    for l in io.lines('libs_probe_n.txt', 'L') do lines[#lines + 1] = '[' .. l .. ']' end
    row('lb', 'io.lines-L', #lines, table.concat(lines, ','))
    lines = {}
    for a, b in io.lines('libs_probe_n.txt', 1, 'n') do lines[#lines + 1] = tostring(a) .. ':' .. tostring(b) end
    row('lb', 'io.lines-1n', #lines, table.concat(lines, ','))
    res('io.lines-missing', function() return io.lines('libs_probe_missing.txt') end)
    f = io.open('libs_probe_n.txt')
    lines = {}
    for n in f:lines('n') do lines[#lines + 1] = fmt(n) end
    row('lb', 'f:lines-n', #lines, table.concat(lines, ','))
    res('f:lines-closed', function() f:close(); local it = f:lines() return it() end)
    -- modes
    f = io.open(A, 'a'); f:write('more\n'); f:close()
    f = io.open(A, 'rb'); row('lb', 'append', (f:read('a'):gsub('\n', '/'))); f:close()
    f = io.open(A, 'r+'); f:write('J'); f:seek('set', 0); row('lb', 'r+', f:read('l')); f:close()
    f = io.open(A, 'w+'); f:write('abc'); f:seek('set', 1); row('lb', 'w+', f:read('a')); f:close()
    f = io.open(A, 'a+'); f:write('def'); f:seek('set', 0); row('lb', 'a+', f:read('a')); f:close()
    f = io.open(A, 'wb'); f:write('x\0y\r\nz'); f:close()
    f = io.open(A, 'rb'); local raw = f:read('a'); f:close()
    row('lb', 'binary', #raw, (raw:gsub('%z', '\\0')))
    f = io.open(A, 'r'); local txt = f:read('a'); f:close()
    row('lb', 'text-mode-read', #txt, (txt:gsub('%z', '\\0')))
    f = io.open(A, 'w'); f:write('a\nb'); f:close()
    f = io.open(A, 'rb'); raw = f:read('a'); f:close()
    row('lb', 'text-mode-write', #raw, raw)
    -- case, trailing dot
    f = io.open(C, 'w'); f:write('case'); f:close()
    res('case-insensitive', function() local g = io.open('libs_probe_case.txt') if not g then return nil end local s = g:read('a') g:close() return s end)
    res('trailing-dot', function() local g = io.open(C .. '.') if not g then return nil end local s = g:read('a') g:close() return s end)
    -- remove and rename
    res('rename', os.rename, A, B)
    res('rename-missing', os.rename, 'libs_probe_missing.txt', 'libs_probe_x.txt')
    f = io.open(A, 'w'); f:write('new'); f:close()
    res('rename-onto', os.rename, A, B)
    res('remove', os.remove, B)
    res('remove-again', os.remove, B)
    res('remove-missing', os.remove, 'libs_probe_missing.txt')
    res('remove-empty', os.remove, '')
    res('remove-dot', os.remove, '.')
    local held = io.open('libs_probe_held.txt', 'w'); held:write('h')
    res('remove-open', os.remove, 'libs_probe_held.txt')
    res('rename-open', os.rename, 'libs_probe_held.txt', 'libs_probe_held2.txt')
    held:close()
    res('io.open-dir', io.open, '.', 'r')
    -- default files
    res('io.type-stdout', io.type, io.stdout)
    res('io.output-is-stdout', function() return io.output() == io.stdout end)
    res('io.write', function() return io.write('') == io.stdout end)
    res('io.close-stdout', function() return io.close() end)
    res('stdout-close', function() return io.stdout:close() end)
    res('io.read-stdin', function() return io.read('l') end)
    res('stdin-seek', function() return io.stdin:seek('cur') end)
    f = io.open(A, 'w'); f:write('in1\nin2\n'); f:close()
    res('io.input-file', function() io.input(A) return io.read('l'), io.read('l'), io.read('l') end)
    res('io.input-restore', function() io.input():close() io.input(io.stdin) return io.input() == io.stdin end)
    res('io.output-file', function() io.output(B) io.write('out') io.output():close() io.output(io.stdout) local g = io.open(B) local s = g:read('a') g:close() return s end)
    res('io.input-missing', function() return io.input('libs_probe_missing.txt') end)
    -- tmpfile, tmpname
    res('tmpfile', function() local t = io.tmpfile() t:write('tmp') t:seek('set') local s = t:read('a') t:close() return io.type(t), s end)
    local ok, name = pcall(os.tmpname)
    row('lb', 'tmpname', ok and 'ok' or 'err', ok and type(name) or name, ok and (name:gsub('%w', 'w')) or '-')
    if ok then
        local g = io.open(name, 'r')
        row('lb', 'tmpname-exists', g and 'yes' or 'no')
        if g then g:close() end
        local w = io.open(name, 'w')
        row('lb', 'tmpname-writable', w and 'yes' or 'no')
        if w then w:close() os.remove(name) end
    end
end

local function system()
    res('execute-none', os.execute)
    res('execute-exit3', os.execute, 'exit 3')
    res('execute-true', os.execute, 'exit 0')
    res('popen', function() local p = io.popen('echo libs_probe') if not p then return 'nil' end local s = p:read('a') local a, b, c = p:close() return io.type(p), s, a, b, c end)
    res('popen-mode-bad', function() return io.popen('echo x', 'rw') end)
    res('getenv-none', os.getenv, 'LIBS_PROBE_NONE')
    res('getenv-path-type', function() return type(os.getenv('PATH')) end)
    res('getenv-bad', function() return os.getenv() end)
    row('lb', 'os.exit', type(os.exit))
    res('setlocale-query', os.setlocale)
    res('setlocale-C', os.setlocale, 'C')
    res('setlocale-C-numeric', os.setlocale, 'C', 'numeric')
    res('setlocale-bogus', os.setlocale, 'libs_probe_no_such_locale')
    res('setlocale-badcat', os.setlocale, 'C', 'bogus')
    res('setlocale-query-after', os.setlocale)
    res('format-after-locale', string.format, '%.1f', 1.5)
end

local function dates()
    local t = 31536000 + 3 * 3600 + 4 * 60 + 5  -- 1971-01-01 03:04:05 UTC, a Friday
    for _, f in ipairs({ '%a', '%A', '%b', '%B', '%c', '%d', '%H', '%I', '%j', '%m', '%M', '%p', '%S', '%U', '%w', '%W',
        '%x', '%X', '%y', '%Y', '%%', '%#c', '%#x', '%#d', '%#H', '%#I', '%#j', '%#m', '%#M', '%#S', '%#U', '%#w',
        '%#W', '%#y', '%#Y', 'x%dy' }) do
        res('date ' .. f, os.date, '!' .. f, t)
    end
    for _, f in ipairs({ '%D', '%e', '%F', '%T', '%E', '%Ec', '%Od', '%#', '%', '%#a', '%z', '%Z', '%C', '%g', '%n', '%t', '%u', '%V', '%G', '%h', '%r', '%R' }) do
        res('date-bad ' .. f, os.date, '!' .. f, t)
    end
    local d = os.date('!*t', t)
    row('lb', 'date-*t', d.year, d.month, d.day, d.hour, d.min, d.sec, d.wday, d.yday, tostring(d.isdst))
    res('date-z-type', function() return type(os.date('%z', t)), type(os.date('%Z', t)) end)
    res('date-default-type', function() return type(os.date()) end)
    res('date-neg', os.date, '!%Y', -1)
    res('date-3000', os.date, '!%Y-%m-%d %H:%M:%S', 32535215999)
    res('date-3001', os.date, '!%Y', 32535216000)
    res('date-huge', os.date, '!%Y', 2 ^ 60)
    res('date-float', os.date, '!%S', 1.5)
    res('date-bad-arg', os.date, '!%Y', 'x')
    res('time-type', function() return math.type(os.time()) end)
    res('time-diff', function() return os.time({ year = 2000, month = 1, day = 1, hour = 12 }) - os.time({ year = 2000, month = 1, day = 1, hour = 0 }) end)
    res('time-noon-default', function() return os.time({ year = 2000, month = 1, day = 1 }) - os.time({ year = 2000, month = 1, day = 1, hour = 0 }) end)
    res('time-norm', function() local x = os.time({ year = 2000, month = 13, day = 32, hour = 0 }) local d2 = os.date('*t', x) return d2.year, d2.month, d2.day end)
    res('time-1960', os.time, { year = 1960, month = 1, day = 1 })
    res('time-1969', os.time, { year = 1969, month = 12, day = 31, hour = 23 })
    res('time-3001', os.time, { year = 3001, month = 1, day = 1 })
    res('time-nomonth', os.time, { year = 2000, day = 1 })
    res('time-field-float', os.time, { year = 2000, month = 1.5, day = 1 })
    res('time-not-table', os.time, 5)
    res('clock-type', function() return math.type(os.clock()) end)
    res('difftime', os.difftime, 5, 3)
    res('difftime-1', function() return os.difftime(5) end)
end

local function modules()
    row('lb', 'package.config', package.config)
    row('lb', 'package.path', package.path)
    row('lb', 'package.cpath', package.cpath)
    row('lb', 'package.searchers', #package.searchers)
    local names = {}
    for k in pairs(package) do names[#names + 1] = k end
    table.sort(names)
    row('lb', 'package keys', table.concat(names, ' '))
    names = {}
    for k in pairs(package.loaded) do names[#names + 1] = k end
    table.sort(names)
    row('lb', 'package.loaded keys', table.concat(names, ' '))
    res('loaded._G', function() return package.loaded._G == _G, package.loaded.io == io, package.loaded.string == string end)
    local f = io.open('libs_probe_mod.lua', 'w')
    f:write('local name, path = ...\nreturn { v = 7, name = name, path = path }\n')
    f:close()
    res('require', function() local m = require(M) return m.v, m.name, m.path end)
    res('require-cached', function() return require(M) == package.loaded[M] end)
    res('require-missing', require, 'libs_probe_none')
    res('require-dotted', require, 'libs_probe_none.sub')
    res('require-bad', require)
    res('searchpath', package.searchpath, M, '.\\?.lua;./?.lua')
    res('searchpath-missing', package.searchpath, 'libs_probe_none', '.\\?.lua;?.x')
    res('searchpath-sep', package.searchpath, 'a.b', '?.lua', '.', '|')
    res('loadlib', package.loadlib, 'libs_probe_none.dll', 'luaopen_x')
    res('loadlib-star', package.loadlib, 'libs_probe_none.dll', '*')
    res('preload', function() package.preload.libs_probe_pre = function(n) return 'pre:' .. n end return require('libs_probe_pre') end)
    -- a module whose file is a compiled chunk
    local bin = string.dump(function() return 'from bytecode' end)
    f = io.open('libs_probe_bin.lua', 'wb'); f:write(bin); f:close()
    res('require-bytecode', require, 'libs_probe_bin')
    res('require-error', function()
        local g = io.open('libs_probe_err.lua', 'w') g:write('error("in module")') g:close()
        local ok, e = pcall(require, 'libs_probe_err')
        os.remove('libs_probe_err.lua')
        return ok, e
    end)
    res('require-syntax', function()
        local g = io.open('libs_probe_syn.lua', 'w') g:write('return +') g:close()
        local ok, e = pcall(require, 'libs_probe_syn')
        os.remove('libs_probe_syn.lua')
        return ok, e
    end)
end

local function probe_line() return debug.getinfo(1, 'l').currentline end
local function dbg()
    res('traceback-type', function() return type(debug.traceback()) end)
    res('traceback-msg', function() local s = debug.traceback('msg', 1) return (s:match('^[^\n]*\n[^\n]*\n[^\n]*')) end)
    res('traceback-nonstring', function() return debug.traceback({}) ~= nil, type(debug.traceback(5)) end)
    res('traceback-level', function() local s = debug.traceback('m', 50) return s end)
    res('getinfo-S', function() local i = debug.getinfo(1, 'S') return i.source, i.short_src, i.what, i.linedefined > 0 end)
    res('getinfo-l', function() return probe_line() > 0 end)
    res('getinfo-C', function() local i = debug.getinfo(print) return i.what, i.source, i.short_src, i.currentline, i.linedefined, i.nups end)
    res('getinfo-u', function() local i = debug.getinfo(function(a, b, ...) end, 'u') return i.nparams, i.isvararg, i.nups end)
    res('getinfo-n', function() local function named() return debug.getinfo(1, 'n') end local i = named() return i.name, i.namewhat end)
    res('getinfo-t', function() local i = debug.getinfo(1, 't') return i.istailcall end)
    res('getinfo-far', function() return debug.getinfo(100) end)
    res('getinfo-badopt', function() return debug.getinfo(1, 'z') end)
    res('getinfo-badopt2', function() return debug.getinfo(1, '>S') end)
    res('getinfo-f', function() local function me() return debug.getinfo(1, 'f').func end return me() ~= nil end)
    res('getinfo-L', function() local i = debug.getinfo(function() local x = 1
        return x end, 'L') local n = 0 for _ in pairs(i.activelines) do n = n + 1 end return n end)
    res('getlocal', function() local abc = 5 return debug.getlocal(1, 1) end)
    res('getlocal-fn', function() return debug.getlocal(function(p, q) end, 2) end)
    res('setlocal', function() local abc = 5 local n = debug.setlocal(1, 1, 9) return n, abc end)
    res('getlocal-bad', function() return debug.getlocal(50, 1) end)
    res('getlocal-C', function() return debug.getlocal(2, 1) end)
    local up = 3
    local function useup() return up end
    res('getupvalue', debug.getupvalue, useup, 1)
    res('setupvalue', function() local n = debug.setupvalue(useup, 1, 4) return n, useup() end)
    res('getupvalue-C', function() return debug.getupvalue(string.gmatch('a', 'a'), 1) end)
    res('upvalueid', function() return type(debug.upvalueid(useup, 1)) end)
    res('upvalueid-bad', function() return debug.upvalueid(useup, 5) end)
    res('upvaluejoin', function() local a, b = 1, 2 local function fa() return a end local function fb() return b end debug.upvaluejoin(fa, 1, fb, 1) return fa() end)
    res('getmetatable-str', function() return debug.getmetatable('').__index == string end)
    res('getmetatable-file', function() return type(debug.getmetatable(io.stdout)), debug.getmetatable(io.stdout) == getmetatable(io.stdout) end)
    res('setmetatable-num', function() debug.setmetatable(5, { __index = { twice = function(x) return x * 2 end } }) local r = (5):twice() debug.setmetatable(5, nil) return r end)
    res('setmetatable-ret', function() local t = {} return debug.setmetatable(t, nil) == t end)
    res('setmetatable-bad', function() return debug.setmetatable({}, 5) end)
    res('registry', function() local r = debug.getregistry() return type(r), type(r._LOADED), r._LOADED == package.loaded, r[2] == _G, type(r[1]) end)
    res('getuservalue', function() return debug.getuservalue(io.stdout) end)
    res('getuservalue-tab', function() return debug.getuservalue({}) end)
    res('setuservalue-bad', function() return debug.setuservalue({}, {}) end)
    res('debug.debug', function() return type(debug.debug) end)
    local names = {}
    for k in pairs(debug) do names[#names + 1] = k end
    table.sort(names)
    row('lb', 'debug keys', table.concat(names, ' '))
    -- hooks
    res('gethook-none', debug.gethook)
    res('sethook-count', function()
        local n = 0
        debug.sethook(function(e) n = n + 1 end, '', 100)
        local h, m, c = debug.gethook()
        for i = 1, 10000 do end
        debug.sethook()
        return n > 0, type(h), m, c
    end)
    res('sethook-line', function()
        local seen = {}
        debug.sethook(function(e, l) seen[#seen + 1] = e .. ':' .. (l and 'n' or '-') end, 'l')
        local x = 1
        x = x + 1
        debug.sethook()
        return seen[1], #seen >= 2
    end)
    res('sethook-call', function()
        local ev = {}
        debug.sethook(function(e) if #ev < 8 then ev[#ev + 1] = e end end, 'cr')
        math.abs(1)
        debug.sethook()
        return table.concat(ev, ',')
    end)
    res('sethook-mask', function() debug.sethook(function() end, 'crl', 7) local _, m, c = debug.gethook() debug.sethook() return m, c end)
    res('gethook-after', debug.gethook)
    res('sethook-error', function()
        local fired = false
        debug.sethook(function() if not fired then fired = true debug.sethook() error('hookerr') end end, '', 1)
        local x = 0
        for i = 1, 10 do x = x + i end
        return x
    end)
    debug.sethook()
    res('sethook-coroutine', function()
        local n = 0
        local co = coroutine.create(function() for i = 1, 1000 do end return 'done' end)
        debug.sethook(co, function() n = n + 1 end, '', 10)
        local ok, v = coroutine.resume(co)
        return ok, v, n > 0, (debug.gethook())
    end)
    res('sethook-badmask', function() debug.sethook(function() end, 'xyz') local _, m = debug.gethook() debug.sethook() return m end)
    res('sethook-getinfo-in-hook', function()
        local src
        debug.sethook(function() src = src or debug.getinfo(2, 'S').short_src end, 'l')
        local y = 1
        debug.sethook()
        return src
    end)
end

function G.run()
    pcall(function()
        local p = package and package.path or ''
        exeDir = p:match('^(.-)\\lua\\%?%.lua')
        if exeDir == '' or exeDir == '!' or exeDir == '.' then exeDir = nil end
    end)
    row('lb', 'start', _VERSION)
    cleanup()
    for _, part in ipairs({ { 'files', files }, { 'system', system }, { 'dates', dates }, { 'modules', modules }, { 'debug', dbg } }) do
        local ok, e = pcall(part[2])
        if not ok then row('lb', 'part-failed', part[1], e) end
        pcall(io.input, io.stdin) pcall(io.output, io.stdout)
    end
    cleanup()
    -- last: the machine's own locale (natively this changes the C library's locale; put back to C after)
    res('setlocale-empty', os.setlocale, '')
    res('format-in-locale', string.format, '%.1f', 1.5)
    pcall(os.setlocale, 'C')
    row('lb', 'end')
end
