package com.monstermilitia.proxy;

import com.monstermilitia.MonsterMilitiaMod;

import net.minecraftforge.fml.common.event.FMLPreInitializationEvent;

/**
 * Client side proxy. The militia logic itself is server driven, so besides logging there is
 * nothing client specific to set up on 1.12.2.
 */
public class ClientProxy extends CommonProxy {

    @Override
    public void preInit(FMLPreInitializationEvent event) {
        super.preInit(event);
        MonsterMilitiaMod.LOGGER.info("Client instance of Monster Militia initialized.");
    }
}
