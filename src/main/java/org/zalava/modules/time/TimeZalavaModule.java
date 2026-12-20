package org.zalava.modules.time;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Properties;
import org.zalava.api.ModuleDescriptor;
import org.zalava.api.ProviderFactory;
import org.zalava.api.ZalavaModule;
import org.zalava.api.extensions.surfaces.ZalavaSurfaceExtension;

public final class TimeZalavaModule implements ZalavaModule {

  static final String MODULE_ID = "zalava-module-time";

  private final List<ProviderFactory> providerFactories;
  private final List<ZalavaSurfaceExtension> surfaceExtensions;

  public TimeZalavaModule() {
    this.providerFactories = List.of(new TimeProviderFactory());
    this.surfaceExtensions = List.of(new TimeSurfaceExtension());
  }

  @Override
  public ModuleDescriptor descriptor() {
    return new ModuleDescriptor(
        MODULE_ID,
        version(),
        "Time",
        "Timezone-aware current-time and conversion tools backed by the JDK time API");
  }

  @Override
  public List<ProviderFactory> providerFactories() {
    return providerFactories;
  }

  @Override
  public List<ZalavaSurfaceExtension> surfaceExtensions() {
    return surfaceExtensions;
  }

  static String version() {
    Properties properties = new Properties();
    try (InputStream input = TimeZalavaModule.class.getResourceAsStream("/module.properties")) {
      if (input == null) {
        throw new IllegalStateException("Missing module version metadata");
      }
      properties.load(input);
    } catch (IOException exception) {
      throw new IllegalStateException("Could not read module version metadata", exception);
    }
    return properties.getProperty("module.version");
  }
}
