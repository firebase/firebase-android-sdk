# Copyright 2021 Google LLC
#
# Licensed under the Apache License, Version 2.0 (the "License");
# you may not use this file except in compliance with the License.
# You may obtain a copy of the License at
#
#      http://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing, software
# distributed under the License is distributed on an "AS IS" BASIS,
# WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
# See the License for the specific language governing permissions and
# limitations under the License.

import click
import os
import re
import requests

from fireci import gradle
from fireci import ci_command

_GITHUB_API_URL = 'https://api.github.com'
_GITHUB_API_VERSION = '2022-11-28'
_REQUEST_TIMEOUT_SECONDS = 30
_REPO_NAME_PATTERN = re.compile(r'^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$')


def _post_pr_comment(auth_token: str, repo_name: str, issue_number: int,
                     body: str) -> None:
  """Posts a comment to the specified GitHub pull request or issue."""
  if not auth_token or '\r' in auth_token or '\n' in auth_token:
    raise ValueError('Invalid GitHub auth token.')
  if not _REPO_NAME_PATTERN.fullmatch(repo_name):
    raise ValueError(f'Invalid GitHub repository name: {repo_name!r}')
  owner, repo = repo_name.split('/', 1)
  if owner in ('.', '..') or repo in ('.', '..'):
    raise ValueError(f'Invalid GitHub repository name: {repo_name!r}')
  if isinstance(issue_number, bool) or issue_number <= 0:
    raise ValueError(f'Invalid issue number: {issue_number}')

  url = f'{_GITHUB_API_URL}/repos/{repo_name}/issues/{issue_number}/comments'
  headers = {
      'Authorization': f'Bearer {auth_token}',
      'Accept': 'application/vnd.github+json',
      'X-GitHub-Api-Version': _GITHUB_API_VERSION,
  }
  response = requests.post(
      url,
      headers=headers,
      json={'body': body},
      timeout=_REQUEST_TIMEOUT_SECONDS,
  )
  response.raise_for_status()


@click.option('--issue_number', 'issue_number', required=True)
@click.option('--repo_name', 'repo_name', required=True)
@click.option('--auth_token', 'auth_token', required=True)
@ci_command()
def api_information(auth_token, repo_name, issue_number):
  """Comments the api information on the pr"""

  gradle.run('apiInformation', '--continue', check=False)

  dir_suffix = 'build/apiinfo'
  comment_string = ""
  for filename in os.listdir(dir_suffix):
    subproject = filename
    formatted_output_lines = []
    with open(os.path.join(dir_suffix, filename), 'r') as f:
      outputlines = f.readlines()
      for line in outputlines:
        if 'error:' in line:
          formatted_output_lines.append(line[line.find('error:'):])
        elif 'warning:' in line:
          formatted_output_lines.append(line[line.find('warning:'):])

    if formatted_output_lines:
      comment_string += 'The public api surface has changed for the subproject {}:\n'.format(subproject)
      comment_string += ''.join(formatted_output_lines)
      comment_string += '\n\n'
  if comment_string:
    comment_string += ('Please update the api.txt files for the subprojects being affected by this change '
                       'by running ./gradlew ${subproject}:generateApiTxtFile. Also perform a major/minor bump accordingly.\n')
    # Comment to github.
    _post_pr_comment(auth_token, repo_name, int(issue_number), comment_string)
    exit(1)
