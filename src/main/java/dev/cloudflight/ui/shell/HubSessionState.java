package dev.cloudflight.ui.shell;

/** Persists transient UI selections across screen re-opens within the current game session. */
public final class HubSessionState {
    public enum WarehouseSubTab { STOCK, CART, INFO }
    public enum SettingsSubTab { FLIGHT, CLOUD, BUILDING, KEYS, UPDATES }

    public NavTab activeTab = NavTab.WAREHOUSE;
    public boolean assistantFlightOpen = false;

    public WarehouseSubTab warehouseTab = WarehouseSubTab.STOCK;
    public String warehouseSearch = "";
    public String warehouseCategory = "all";
    public String warehouseEnchantment = "";
    public String warehouseEnchantmentLabel = "全部";
    public int warehouseCategoryPage = 0;
    public int warehouseScrollY = 0;
    public boolean warehouseExpandBoxes = true;
    public boolean warehouseShowZeroStock = true;
    public boolean warehouseSortByCount = true;
    public String warehouseSelectedKey = "";
    public String warehouseRecipient = "";
    public String warehouseInfoKind = "流水";
    public boolean warehouseNarrowCartPreview = false;

    public int buildingTab,buildingScroll,buildingListPage;
    public boolean buildingOnlyMissing,buildingShowAllChecks;
    public String buildingViewedProject="";

    public String assistantSearch = "";
    public int assistantPage = 0;

    public SettingsSubTab settingsTab = SettingsSubTab.FLIGHT;

    public void resetForConnectionChange() {
        warehouseScrollY = 0;
        warehouseSelectedKey = "";
        warehouseRecipient = "";
    }
}
