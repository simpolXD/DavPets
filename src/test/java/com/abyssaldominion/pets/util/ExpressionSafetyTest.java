package com.abyssaldominion.pets.util;
import org.junit.jupiter.api.Test;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;
class ExpressionSafetyTest {
 @Test void tierAndDeprecatedLevelUseTheSameNumericVariable(){assertEquals(14,Expression.parse("2 * %tier% + %level%").eval(14.0/3),1e-8);}
 @Test void unknownVariablesAndNonfiniteArithmeticAreRejected(){assertThrows(IllegalArgumentException.class,()->Expression.parse("%typo%").eval(1));assertThrows(IllegalArgumentException.class,()->Expression.parse("1 / 0").eval(1));assertThrows(IllegalArgumentException.class,()->Expression.parse("1000000000000000000000000000000000000000000000000 ^ 1000").eval(1));}
 @Test void complexityIsBoundedBeforeRecursiveParsing(){assertThrows(IllegalArgumentException.class,()->Expression.parse("(".repeat(100)+"1"+")".repeat(100)));assertThrows(IllegalArgumentException.class,()->Expression.parse("1+".repeat(300)+"1"));}
 @Test void standardLegacyArithmeticRemainsSupported(){assertEquals(42,Expression.parse("max(2, 3) * 10 + sqrt(144)").eval(Map.of()),1e-8);assertEquals(4,Expression.parse("-2 ^ 2 + 8").eval(Map.of()),1e-8);}
}
