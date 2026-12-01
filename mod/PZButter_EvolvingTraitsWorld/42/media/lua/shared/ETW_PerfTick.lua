---ETW_Perf: routes ETW per-tick handlers through the single Java tick dispatcher (etw.perf.Tick).
---Gates: "always" fn(), "players" fn(player) per online player, "local" / "sleepMoodle" fn(localPlayer).
---Java skips calls when the gate (traits, ETW tick state, moodle data) says there is no work.
---Without the jar, falls back to plain Events.OnTick with no gating, i.e. upstream ETW behavior.
local ETW_PerfTick = {}

---@type table<string, function>
local fallbackHandlers = {}
-- PZ Butter: modopt-24 0.1: one line per lane that falls back
local warned = {}
local function warnFallback(global)
	if not warned[global] then
		warned[global] = true
		print("[PZButter_EvolvingTraitsWorld] " .. global .. " missing at register: stock events used")
	end
end

---@param id string
---@param fn function
---@param gate string|nil
---@param traits CharacterTrait[]|nil
function ETW_PerfTick.register(id, fn, gate, traits)
	if etwPerfTickRegister then
		etwPerfTickRegister(id, fn, gate or "always", traits)
		return
	end
	warnFallback("etwPerfTickRegister")
	ETW_PerfTick.unregister(id)
	local handler = fn
	if gate == "players" then
		local ETW_CommonFunctions = require("ETW_CommonFunctions")
		handler = function()
			local players = ETW_CommonFunctions.playersList()
			for i = 0, players:size() - 1 do
				fn(players:get(i))
			end
		end
	elseif gate == "local" or gate == "sleepMoodle" then
		handler = function()
			local player = getPlayer()
			if player then
				fn(player)
			end
		end
	end
	fallbackHandlers[id] = handler
	Events.OnTick.Add(handler)
end

---@param id string
function ETW_PerfTick.unregister(id)
	if etwPerfTickUnregister then
		etwPerfTickUnregister(id)
		return
	end
	local handler = fallbackHandlers[id]
	if handler then
		Events.OnTick.Remove(handler)
		fallbackHandlers[id] = nil
	end
end

---ETW-3: minute-lane registration. With ETWPerf.jar the handler runs on the ticks following the
---minute rollover, one lane entry per tick, instead of in the minute's own frame; without the
---jar it keeps the target's exact upstream behavior (plain Events.EveryOneMinute).
---@param fn function
function ETW_PerfTick.registerMinute(fn)
	if etwPerfMinuteRegister then
		etwPerfMinuteRegister(fn)
		return
	end
	ETW_PerfTick.unregisterMinute(fn)
	Events.EveryOneMinute.Add(fn)
end

---ETW-3: minute-lane removal; without the jar it is the target's own Events.Remove.
---@param fn function
function ETW_PerfTick.unregisterMinute(fn)
	if etwPerfMinuteUnregister then
		etwPerfMinuteUnregister(fn)
		return
	end
	Events.EveryOneMinute.Remove(fn)
end

-- PZ Butter: ETW-3 (plan 16): one line when the lane installs, one when it stays off.
print(etwPerfMinuteRegister and "[PZButter_EvolvingTraitsWorld] ETW-3 on" or "[PZButter_EvolvingTraitsWorld] ETW-3 off (ETWPerf.jar not loaded or outdated)")

return ETW_PerfTick
