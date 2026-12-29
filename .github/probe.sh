#!/bin/bash
CP=$(find ~/.gradle/caches -name '*.jar' | grep -v sources | tr '\n' ':')
# print the call/field references made by selected methods
body(){ echo "=== $1 $2"; javap -classpath "$CP" -c -p "$1" | awk -v m="$2" '/^  [^ ].*\(.*;$/{f=($0 ~ "[ .]" m "\\(")} f' | grep -E '^  [^ ]|invoke|getfield|putfield|getstatic|ireturn|if|const' | head -80; }
E=net.minecraft.world.entity.Entity
for m in isClientAuthoritative getMoveSimulationType canSimulateMovement isLocalInstanceAuthoritative isEffectiveAi; do body $E $m; done
body net.minecraft.world.entity.player.Player isClientAuthoritative
body net.minecraft.server.level.ServerPlayer tick
body net.minecraft.server.level.ServerPlayer doTick
body net.minecraft.world.entity.LivingEntity aiStep
body net.minecraft.world.entity.player.Player aiStep
body net.minecraft.server.level.ServerPlayer isInvulnerableTo
body net.minecraft.server.MinecraftServer tickServer
body net.minecraft.server.network.ServerGamePacketListenerImpl handleClientCommand
