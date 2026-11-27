package com.monstermilitia.proxy;

import com.monstermilitia.MonsterMilitiaMod;

import net.minecraftforge.fml.common.event.FMLInitializationEvent;
import net.minecraftforge.fml.common.event.FMLPostInitializationEvent;
import net.minecraftforge.fml.common.event.FMLPreInitializationEvent;

/**
 * Server side proxy: Monster Militia has no registries of its own, so the common side only logs.
 */
public class CommonProxy {

    public void preInit(FMLPreInitializationEvent event) {
        MonsterMilitiaMod.LOGGER.debug("Common proxy pre-init.");
    }

    public void init(FMLInitializationEvent event) {
        MonsterMilitiaMod.LOGGER.debug("Common proxy init.");
    }

    public void postInit(FMLPostInitializationEvent event) {
        MonsterMilitiaMod.LOGGER.debug("Common proxy post-init.");
    }
}
