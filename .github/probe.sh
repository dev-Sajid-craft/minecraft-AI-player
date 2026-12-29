#!/bin/bash
CP=$(find ~/.gradle/caches -name '*.jar' | grep -v sources | tr '\n' ':')
for c in net.minecraft.server.level.ServerPlayer net.minecraft.world.entity.player.Player net.minecraft.world.entity.LivingEntity \
  net.minecraft.server.network.ServerGamePacketListenerImpl net.minecraft.server.network.CommonListenerCookie net.minecraft.network.Connection \
  net.minecraft.server.players.PlayerList net.minecraft.server.MinecraftServer net.minecraft.server.dedicated.DedicatedServer \
  net.minecraft.server.level.ServerPlayerGameMode net.minecraft.world.entity.player.Inventory net.minecraft.world.food.FoodData \
  net.minecraft.server.level.ClientInformation net.minecraft.world.entity.Entity net.minecraft.world.level.storage.LevelResource \
  net.minecraft.commands.Commands net.minecraft.commands.CommandSourceStack net.minecraft.server.players.NameAndId net.minecraft.world.item.ItemStack; do
  echo "=== $c"; javap -classpath "$CP" -protected "$c" | grep -v 'static final .* DATA_' 
done
