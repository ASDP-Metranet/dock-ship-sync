package com.asdp.ferizy.dockshipsync.cloud;
import static org.assertj.core.api.Assertions.*;
import org.junit.jupiter.api.Test;
class QueueRouterTest {
 @Test void routesPerHarbor(){assertThat(new QueueRouter().destination(1,10)).isEqualTo("FERIZY.DOCK_SHIP.BRANCH.001.HARBOR.010");}
 @Test void rejectsMissingSite(){assertThatThrownBy(()->new QueueRouter().destination(1,null)).isInstanceOf(IllegalArgumentException.class);}
}
