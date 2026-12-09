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
@rem Deprecated name of toddysoft-simulation-bridge.cmd, kept for existing start scripts; it will be removed.
@echo off
echo toddysoft-bridge-factory-io is deprecated, use toddysoft-simulation-bridge 1>&2
call "%~dp0toddysoft-simulation-bridge.cmd" %*
