package org.gms.client.inventory;

import org.gms.client.Client;
import org.gms.config.GameConfig;
import org.gms.constants.game.ExpTable;
import org.gms.dao.entity.GameConfigDO;
import org.gms.manager.ServerManager;
import org.gms.property.ServiceProperty;
import org.gms.service.ConfigService;
import org.gms.util.Randomizer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.context.ApplicationContext;
import org.springframework.context.MessageSource;
import org.springframework.context.support.StaticMessageSource;

import javax.sql.DataSource;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

class EquipLevelUpTest {
    private final List<GameConfigDO> settings = new ArrayList<>();

    @BeforeAll
    static void bootHostContext() {
        var context = mock(ApplicationContext.class);
        var properties = mock(ServiceProperty.class);
        when(properties.getLanguage()).thenReturn("zh-CN");
        when(context.getBean(ServiceProperty.class)).thenReturn(properties);
        when(context.getBean(ConfigService.class)).thenReturn(mock(ConfigService.class));
        when(context.getBean(DataSource.class)).thenReturn(mock(DataSource.class, RETURNS_DEEP_STUBS));
        var messages = new StaticMessageSource();
        messages.setUseCodeAsDefaultMessage(true);
        when(context.getBean(anyString(), eq(MessageSource.class))).thenReturn(messages);
        new ServerManager().setApplicationContext(context);
    }

    private void configure(String code, Object value) {
        var setting = GameConfigDO.builder().configType("server").configSubType("Game Mechanics")
                .configCode(code).configClazz(value.getClass().getName()).configValue(value.toString()).build();
        settings.add(setting);
        GameConfig.add(setting);
    }

    @AfterEach
    void clearSettings() {
        settings.forEach(GameConfig::remove);
    }

    @ParameterizedTest
    @CsvSource(nullValues = "missing", value = {
            "1072042, missing, 3, 4, 1",
            "1072042, true,    3, 4, 1",
            "1072042, false,   3, 4, 0",
            "1072042, false,   0, 0, 0",
            "1072361, false,   0, 1, 0"
    })
    void speedAndJumpSettingPreservesOtherLevelUpBonuses(int itemId, Boolean enabled, short initialStr,
                                                         int expectedStr, int movementGain) {
        configure("use_equipment_level_up", 2);
        configure("max_equipment_level_up_stat_up", 10);
        configure("max_equipment_stat", 32767);
        if (enabled != null) {
            configure("use_equipment_level_up_speed_jump", enabled);
        }

        // 1072042 只能提升已有属性；1072361 的 WZ 成长可以从零增加力量。
        var equip = new Equip(itemId, (short) -7);
        equip.setStr(initialStr);
        equip.setSpeed((short) 4);
        equip.setJump((short) 5);
        equip.setItemExp(ExpTable.getEquipExpNeededForLevel(1));
        try (var random = mockStatic(Randomizer.class)) {
            random.when(() -> Randomizer.rand(anyInt(), anyInt())).thenReturn(1);
            equip.gainItemExp(mock(Client.class), 0);
        }

        assertEquals(2, equip.getItemLevel());
        assertEquals(expectedStr, equip.getStr());
        assertEquals(4 + movementGain, equip.getSpeed());
        assertEquals(5 + movementGain, equip.getJump());
    }
}
