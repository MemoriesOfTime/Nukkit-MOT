package cn.nukkit.block;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;

class BlockNetherVinesAgeTest {

    @ParameterizedTest
    @ValueSource(ints = {Block.WEEPING_VINES, Block.TWISTING_VINES})
    void everyAgeIsKept(int id) {
        BlockVinesNether vines = (BlockVinesNether) Block.get(id);
        for (int age = 0; age <= vines.getMaxVineAge(); age++) {
            vines.setVineAge(age);
            assertEquals(age, vines.getVineAge());
        }
        vines.setVineAge(vines.getMaxVineAge() + 5);
        assertEquals(vines.getMaxVineAge(), vines.getVineAge());
    }
}
