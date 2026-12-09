package io.github.flux.phonebyflux

import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.core.registries.Registries
import net.minecraft.resources.ResourceKey
import net.minecraft.world.item.Item
import net.minecraft.core.Registry

object PhoneItems {
	@JvmField
	val FLUX_PHONE: Item = Registry.register(
		BuiltInRegistries.ITEM,
		Phonebyflux.id("flux_phone"),
		Item(
			Item.Properties().setId(
				ResourceKey.create(Registries.ITEM, Phonebyflux.id("flux_phone"))
			)
		)
	)
}
