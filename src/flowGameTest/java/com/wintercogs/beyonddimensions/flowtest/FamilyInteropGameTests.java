package com.wintercogs.beyonddimensions.flowtest;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("beyonddimensions")
@PrefixGameTestTemplate(false)
public final class FamilyInteropGameTests {
    @GameTest(template="flow_fixture")
    public static void independentModSeesOnlyItsScopedRegistration(GameTestHelper helper) throws ReflectiveOperationException {
        var mods=ModList.get();
        if(!mods.isLoaded("resourceflow") || !mods.isLoaded("flow_consumer_b"))
            throw new AssertionError("not running both bridge and independent consumer");
        var c=Class.forName("example.flow_consumer_b.AddonB");
        c.getMethod("verify",boolean.class).invoke(null,mods.isLoaded("flow_provider_a"));
        helper.succeed();
    }
}
