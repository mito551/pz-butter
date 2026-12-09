-- PZ Butter patch for TVRadio ReInvented (boot class, 2026-12-10): upstream initVideos
-- creates all 16 TV/VHS VideoTextures eagerly at OnGameStart (modprofile: 907 ms | 1 call).
-- The videos table is only consumed at channel play (self.videos[name]); make it lazy so
-- boot pays nothing and each video is created the first time a channel actually plays it.
local P = "../../../../workshop/content/108600/3420581050/mods/TVRadio Reinvented/42/media/videos/"

local PATHS = {
    TV_200 = P .. "TV_200.bik",
    TV_201 = P .. "TV_201.bik",
    TV_203_C = P .. "TV_203_C.bik",
    TV_203_S = P .. "TV_203_S.bik",
    TV_203_W = P .. "TV_203_W.bik",
    TV_204 = P .. "TV_204.bik",
    TV_205 = P .. "TV_205.bik",
    TV_206 = P .. "TV_206.bik",
    TV_207 = P .. "TV_207.bik",
    TV_208 = P .. "TV_208.bik",
    TV_209 = P .. "TV_209.bik",
    TV_210 = P .. "TV_210.bik",
    TV_Ad = P .. "TV_Ad.bik",
    TV_Static = P .. "TV_Static.bik",
    VHS_CarZone = P .. "VHS_CarZone.bik",
    VHS_Noise = P .. "VHS_Noise.bik",
}

if not (RWMMergedTV and type(RWMMergedTV.getAllVideos) == "function") then
    return
end
if _G.PZBTVRadioVideos then return end
_G.PZBTVRadioVideos = true

local lazy = setmetatable({}, {
    __index = function(t, name)
        -- upstream keys include the .bik extension; PATHS keys are the bare names
        local path = PATHS[name] or (type(name) == "string" and name:sub(-4) == ".bik" and PATHS[name:sub(1, -5)] or nil)
        if not path then return nil end
        local tex = VideoTexture.getOrCreate(path, 160, 120, false)
        rawset(t, name, tex)
        return tex
    end,
})

RWMMergedTV.videos = lazy
-- upstream initVideos calls this to fill the table; nothing to fill any more
RWMMergedTV.getAllVideos = function() end
