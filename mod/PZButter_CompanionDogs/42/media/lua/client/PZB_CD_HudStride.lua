-- TODO: Variant rounds (V-013)
-- PZ Butter fix for Companion Dogs: CD-5. The paw-button layout in the HUD prerender runs every 8th frame.
-- Companion Dogs' wrapper returns at once when self.cdDogStatusBtn is nil (its only reader), so this
-- outermost wrapper hides the field on 7 of 8 frames and puts it back after the call.
require "ISUI/ISEquippedItem"
require "CompanionDogs_StatusUI"

if ISEquippedItem.pzbCdStride then return end
ISEquippedItem.pzbCdStride = true

local chain = ISEquippedItem.prerender
function ISEquippedItem:prerender()
    local btn = self.pzbCdBtn
    if self.cdDogStatusBtn then btn = self.cdDogStatusBtn; self.pzbCdBtn = btn end
    if not btn then return chain(self) end
    local n = (self.pzbCdN or 0) + 1
    self.pzbCdN = n
    if n % 8 == 1 then
        self.cdDogStatusBtn = btn
        return chain(self)
    end
    self.cdDogStatusBtn = nil
    chain(self)
    self.cdDogStatusBtn = btn
end
print("[PZButter_CompanionDogs] HUD stride on")
