@rem Copyright 2026 Christofer Dutz
@rem
@rem Licensed under the Apache License, Version 2.0 (the "License");
@rem you may not use this file except in compliance with the License.
@rem You may obtain a copy of the License at
@rem
@rem     https://www.apache.org/licenses/LICENSE-2.0
@rem
@rem Unless required by applicable law or agreed to in writing, software
@rem distributed under the License is distributed on an "AS IS" BASIS,
@rem WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
@rem See the License for the specific language governing permissions and
@rem limitations under the License.
@rem
@rem Starts the ToddySoft Bridge for Factory I/O: toddysoft-bridge-factory-io [run|set-password] [--data <dir>] [--port <n>]
@rem Needs Java 22 or newer (JAVA_HOME or java on the PATH).
@echo off
setlocal
set "HOME_DIR=%~dp0.."
set "JAVA=java"
if defined JAVA_HOME set "JAVA=%JAVA_HOME%\bin\java"
"%JAVA%" --enable-native-access=ALL-UNNAMED -cp "%HOME_DIR%\conf;%HOME_DIR%\lib\*;%HOME_DIR%\drivers\*" com.toddysoft.bridge.factoryio.Bridge %*
exit /b %ERRORLEVEL%
